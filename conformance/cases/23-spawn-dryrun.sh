# 23-spawn-dryrun: prints the plan, touches nothing.
out=$(gork spawn polecat PRX-1 --dry-run); rc=$?
assert_exit 0 "$rc" "dry-run exits 0"
assert_contains "polecat_PRX-1" "$out" "plan names the session"
assert_contains "worktree:" "$out" "plan lists worktree"
assert_contains "branch:" "$out" "plan lists branch"
assert_contains "runtime:" "$out" "plan lists runtime"
assert_contains "first turn:" "$out" "plan lists first turn"
assert_contains "role|" "$out" "plan lists the role layer line"
assert_contains "|yes" "$out" "role layer resolves (example prompt shipped)"

# Redundant role_ prefix in slug is normalized.
out2=$(gork spawn polecat polecat_PRX-9 --dry-run)
assert_contains "session:    polecat_PRX-9" "$out2" "redundant role_ prefix stripped"

# Nothing created.
[[ -d "$GORK_CITY_DIR/worktrees/polecat_PRX-1" ]] && wt=yes || wt=no
assert_eq "no" "$wt" "no worktree created by dry-run"
n=$(tmux -L "$GORK_TMUX_SOCKET" list-windows -t "$GORK_CITY" 2>/dev/null | wc -l | tr -d ' ')
assert_eq "0" "$n" "no tmux window created by dry-run"
