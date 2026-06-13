# 24-spawn-lifecycle: real spawn against the stub runtime; collision; reuse.
export GORK_AUTOACCEPT_TIMEOUT=1   # stub shows no dialog; keep auto-accept short

out=$(gork spawn polecat PRX-1 2>&1); rc=$?
assert_exit 0 "$rc" "spawn exits 0"

wt="$GORK_CITY_DIR/worktrees/polecat_PRX-1"
[[ -d "$wt" ]] && d=yes || d=no
assert_eq "yes" "$d" "worktree created under city-dir"

names=$(tmux -L "$GORK_TMUX_SOCKET" list-windows -t "$GORK_CITY" -F '#{window_name}')
assert_contains "polecat_PRX-1" "$names" "tmux window created"

# composed system prompt present and contains the role layer
pp="$wt/.gorkorch/.spawn/system-prompt.md"
[[ -f "$pp" ]] && p=yes || p=no
assert_eq "yes" "$p" "composed system-prompt written"
assert_contains "polecat" "$(cat "$pp" 2>/dev/null)" "prompt contains role layer"

# identity env reached the runtime (stub dumped it in cwd)
sleep 0.5
envdump=$(cat "$wt/.stub-env" 2>/dev/null)
assert_contains "AGENT_ROLE=polecat" "$envdump" "AGENT_ROLE injected"
assert_contains "AGENT_SESSION=polecat_PRX-1" "$envdump" "AGENT_SESSION injected"
assert_contains "AGENT_CITY=testcity" "$envdump" "AGENT_CITY injected"
assert_contains "PWD=$wt" "$envdump" "window opened in the worktree"

# collision: same session again -> exit 2
out=$(gork spawn polecat PRX-1 2>&1); rc=$?
assert_exit 2 "$rc" "re-spawn collision exits 2"

# reuse-worktree: kill the window, respawn into the existing worktree
tmux -L "$GORK_TMUX_SOCKET" kill-window -t polecat_PRX-1
sleep 0.2
out=$(gork spawn polecat PRX-1 --reuse-worktree 2>&1); rc=$?
assert_exit 0 "$rc" "reuse-worktree respawn exits 0"
names=$(tmux -L "$GORK_TMUX_SOCKET" list-windows -t "$GORK_CITY" -F '#{window_name}')
assert_contains "polecat_PRX-1" "$names" "window recreated on reuse"
