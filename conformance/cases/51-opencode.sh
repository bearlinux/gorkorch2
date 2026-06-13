# 51-opencode: spawn against the opencode adapter — agent file + opencode.json.
export GORK_AUTOACCEPT_TIMEOUT=1
out=$(gork spawn polecat OC-1 --runtime opencode 2>&1); rc=$?
assert_exit 0 "$rc" "opencode spawn exits 0"

wt="$GORK_CITY_DIR/worktrees/polecat_OC-1"
pp="$wt/.opencode/agents/polecat.md"
[[ -f "$pp" ]] && a=yes || a=no; assert_eq "yes" "$a" "opencode agent file written at .opencode/agents/<role>.md"
assert_contains "polecat" "$(cat "$pp" 2>/dev/null)" "composed role layer present"

[[ -f "$wt/opencode.json" ]] && j=yes || j=no; assert_eq "yes" "$j" "opencode.json written"
assert_json '.permission.question == "deny"' "$(cat "$wt/opencode.json" 2>/dev/null)" "question: deny"
assert_json 'has("external_directory")' "$(cat "$wt/opencode.json" 2>/dev/null)" "external_directory allowlist present"

names=$(tmux -L "$GORK_TMUX_SOCKET" list-windows -t "$GORK_CITY" -F '#{window_name}' 2>/dev/null)
assert_contains "polecat_OC-1" "$names" "opencode window created"
