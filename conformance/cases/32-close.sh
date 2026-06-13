# 32-close: removes ephemeral worktree then kills the window; keeps persistent;
# refuses ambiguous self-resolve; exit 4 for unknown.
export GORK_AUTOACCEPT_TIMEOUT=1

# ephemeral (polecat): worktree removed, window killed
gork spawn polecat PRX-1 >/dev/null 2>&1
wt="$GORK_CITY_DIR/worktrees/polecat_PRX-1"
[[ -d "$wt" ]] && d=yes || d=no; assert_eq "yes" "$d" "spawned worktree present"
out=$(gork close polecat_PRX-1 2>&1); rc=$?
assert_exit 0 "$rc" "close ephemeral exits 0"
names=$(tmux -L "$GORK_TMUX_SOCKET" list-windows -t "$GORK_CITY" -F '#{window_name}' 2>/dev/null)
case "$names" in *polecat_PRX-1*) gone=no;; *) gone=yes;; esac
assert_eq "yes" "$gone" "window killed"
[[ -d "$wt" ]] && r=yes || r=no; assert_eq "no" "$r" "ephemeral worktree removed"

# persistent (mayor): worktree retained
gork spawn mayor M-1 >/dev/null 2>&1
wtm="$GORK_CITY_DIR/worktrees/mayor_M-1"
gork close mayor_M-1 >/dev/null 2>&1
[[ -d "$wtm" ]] && rk=yes || rk=no; assert_eq "yes" "$rk" "persistent-role worktree retained"

# unknown target -> 4
out=$(gork close nonexist_x 2>&1); rc=$?
assert_exit 4 "$rc" "close unknown exits 4"

# self-close without $TMUX_PANE -> refused (3)
out=$(env -u TMUX_PANE gork close 2>&1); rc=$?
assert_exit 3 "$rc" "self-close without TMUX_PANE refuses (3)"
