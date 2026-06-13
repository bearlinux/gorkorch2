# 40-kill: dirty-refuse / --force / clean kill / unknown / --all-stopped.
export GORK_AUTOACCEPT_TIMEOUT=1

# dirty tracked file -> refuse without --force
gork spawn polecat PRX-1 >/dev/null 2>&1
wt="$GORK_CITY_DIR/worktrees/polecat_PRX-1"
echo "agent edit" >> "$wt/README.md"
out=$(gork kill polecat_PRX-1 2>&1); rc=$?
assert_exit 3 "$rc" "kill dirty refuses (3)"
[[ -d "$wt" ]] && d=yes || d=no; assert_eq "yes" "$d" "dirty worktree preserved"

out=$(gork kill polecat_PRX-1 --force 2>&1); rc=$?
assert_exit 0 "$rc" "kill --force succeeds"
[[ -d "$wt" ]] && r=yes || r=no; assert_eq "no" "$r" "worktree removed by --force"

# clean spawn (only gork metadata) kills without --force
gork spawn polecat PRX-2 >/dev/null 2>&1
out=$(gork kill polecat_PRX-2 2>&1); rc=$?
assert_exit 0 "$rc" "kill clean worktree succeeds without --force"

# unknown -> 4
out=$(gork kill nonexist_x 2>&1); rc=$?
assert_exit 4 "$rc" "kill unknown exits 4"

# --all-stopped reaps a dead-pane window
tmux -L "$GORK_TMUX_SOCKET" set-option -g remain-on-exit on
tmux -L "$GORK_TMUX_SOCKET" new-window -t "$GORK_CITY" -n polecat_DEAD 'true'
sleep 0.3
out=$(gork kill --all-stopped 2>&1); rc=$?
assert_exit 0 "$rc" "kill --all-stopped exits 0"
names=$(tmux -L "$GORK_TMUX_SOCKET" list-windows -t "$GORK_CITY" -F '#{window_name}' 2>/dev/null)
case "$names" in *polecat_DEAD*) reaped=no;; *) reaped=yes;; esac
assert_eq "yes" "$reaped" "dead-pane window reaped"
