# 31-send: paste-inject delivery with runtime-aware mid-turn refusal.
tmux -L "$GORK_TMUX_SOCKET" new-session -d -s "$GORK_CITY" -n _placeholder
tmux -L "$GORK_TMUX_SOCKET" new-window -t "$GORK_CITY" -n polecat_IDLE 'gork-stub-runtime idle'
tmux -L "$GORK_TMUX_SOCKET" new-window -t "$GORK_CITY" -n polecat_BUSY 'gork-stub-runtime running'
sleep 0.4

out=$(gork send polecat_IDLE "hello there" 2>&1); rc=$?
assert_exit 0 "$rc" "send to idle pane delivers"

out=$(gork send polecat_BUSY "nudge" 2>&1); rc=$?
assert_exit 3 "$rc" "send to mid-turn pane refuses (3)"
assert_contains "mid-turn" "$out" "reports busy detail"

out=$(gork send polecat_BUSY "nudge" --force-mid-turn 2>&1); rc=$?
assert_exit 0 "$rc" "--force-mid-turn overrides"

out=$(gork send polecat_NOPE "x" 2>&1); rc=$?
assert_exit 4 "$rc" "unknown session exits 4"
