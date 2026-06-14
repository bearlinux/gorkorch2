# 47-extra (§2.1): extra_args / extra_env with ${var} interpolation; env
# precedence (.env < role.env < extra_env < --env); runtime_overrides.extra_env
# shallow-merge; unknown ${var} aborts (exit 2). Observed via the stub-env dump.
export GORK_AUTOACCEPT_TIMEOUT=1

# extra_args ${worktree} -> argv; extra_env ${role}-${slug} -> window env
yq -i '.runtimes.claude-code.extra_args = ["--wt", "${worktree}"]' "$GORK_CITY_FILE"
yq -i '.runtimes.claude-code.extra_env.GREETING = "${role}-${slug}"' "$GORK_CITY_FILE"
gork spawn polecat EX-1 >/dev/null 2>&1
sleep 0.4
wt="$GORK_CITY_DIR/worktrees/polecat_EX-1"
dump=$(cat "$wt/.stub-env" 2>/dev/null)
assert_contains "--wt $wt" "$dump" "extra_args \${worktree} interpolated into the argv"
assert_contains "GREETING=polecat-EX-1" "$dump" "extra_env \${role}-\${slug} interpolated into window env"

# --env wins over extra_env
yq -i '.runtimes.claude-code.extra_env.OWNER = "ee"' "$GORK_CITY_FILE"
gork spawn polecat EX-2 --env OWNER=cli >/dev/null 2>&1
sleep 0.4
dump=$(cat "$GORK_CITY_DIR/worktrees/polecat_EX-2/.stub-env" 2>/dev/null)
assert_contains "OWNER=cli" "$dump" "--env wins over extra_env"
case "$dump" in *"OWNER=ee"*) lose=present;; *) lose=absent;; esac
assert_eq "absent" "$lose" "extra_env value shadowed by --env"

# runtime_overrides.extra_env shallow-merges over the runtime extra_env
yq -i '.runtimes.claude-code.extra_env = {"EE_A":"1","EE_B":"2"}' "$GORK_CITY_FILE"
yq -i '.roles.polecat.runtime_overrides.extra_env = {"EE_B":"3","EE_C":"4"}' "$GORK_CITY_FILE"
gork spawn polecat EX-3 >/dev/null 2>&1
sleep 0.4
dump=$(cat "$GORK_CITY_DIR/worktrees/polecat_EX-3/.stub-env" 2>/dev/null)
assert_contains "EE_A=1" "$dump" "base extra_env key kept"
assert_contains "EE_B=3" "$dump" "override replaces the shared extra_env key"
assert_contains "EE_C=4" "$dump" "override adds a new extra_env key"

# escapes: $$ -> literal $, $${ -> literal ${ (no interpolation)
yq -i 'del(.roles.polecat.runtime_overrides)' "$GORK_CITY_FILE"
yq -i '.runtimes.claude-code.extra_env = {"LIT": "a$${b}c$$d"}' "$GORK_CITY_FILE"
gork spawn polecat EX-5 >/dev/null 2>&1
sleep 0.4
dump=$(cat "$GORK_CITY_DIR/worktrees/polecat_EX-5/.stub-env" 2>/dev/null)
assert_contains 'LIT=a${b}c$d' "$dump" "\$\$ and \$\${ escape to literal \$ and \${"

# unknown ${var} in extra_args aborts (exit 2)
yq -i '.runtimes.claude-code.extra_args = ["${nope}"]' "$GORK_CITY_FILE"
out=$(gork spawn polecat EX-4 2>&1); rc=$?
assert_exit 2 "$rc" "unknown \${var} in extra_args -> exit 2"
