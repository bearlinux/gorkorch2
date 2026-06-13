# 12-list: empty envelope (no session) and non-empty (placeholder filtered).
out=$(gork list --output json); rc=$?
assert_exit 0 "$rc" "list with no session exits 0"
assert_json '.windows | length == 0' "$out" "empty windows array"
assert_json '.session == "testcity"' "$out" "session is the city"

# Stand up the city session + a stub agent window directly (spawn is Phase 2).
tmux -L "$GORK_TMUX_SOCKET" new-session -d -s "$GORK_CITY" -n _placeholder
tmux -L "$GORK_TMUX_SOCKET" new-window -t "$GORK_CITY" -n polecat_PRX-1 'gork-stub-runtime idle'
sleep 0.3

out=$(gork list --output json); rc=$?
assert_exit 0 "$rc" "list non-empty exits 0"
assert_json '.windows | length == 1' "$out" "one window (placeholder filtered out)"
assert_json '.windows[0].name == "polecat_PRX-1"' "$out" "agent window name"
assert_json '.windows[0].pid > 0' "$out" "pane pid present"
assert_json '.windows[0].index >= 0' "$out" "window index present"
