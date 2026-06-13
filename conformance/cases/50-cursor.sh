# 50-cursor: spawn against the cursor adapter — rule file + workspace trust.
export GORK_AUTOACCEPT_TIMEOUT=1
out=$(gork spawn polecat CUR-1 --runtime cursor 2>&1); rc=$?
assert_exit 0 "$rc" "cursor spawn exits 0"

wt="$GORK_CITY_DIR/worktrees/polecat_CUR-1"
pp="$wt/.cursor/rules/role.md"
[[ -f "$pp" ]] && a=yes || a=no; assert_eq "yes" "$a" "cursor rule file written"
assert_contains "alwaysApply: true" "$(cat "$pp" 2>/dev/null)" "alwaysApply frontmatter"
assert_contains "polecat" "$(cat "$pp" 2>/dev/null)" "composed role layer present"

names=$(tmux -L "$GORK_TMUX_SOCKET" list-windows -t "$GORK_CITY" -F '#{window_name}' 2>/dev/null)
assert_contains "polecat_CUR-1" "$names" "cursor window created"

n=$(find "$GORK_CURSOR_ROOT/projects" -name .workspace-trusted 2>/dev/null | wc -l | tr -d ' ')
assert_eq "1" "$n" "workspace pre-trusted under test root (not real ~/.cursor)"
