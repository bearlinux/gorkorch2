# 33-cursor-bg (§374): cursor background-shell work classifies the pane mid-turn
# even when the prompt looks idle, so send refuses.
yq -i '.runtimes.cursor.background_patterns = ["bg-shell-running"]' "$GORK_CITY_FILE"
yq -i '.roles.curagent.runtime = "cursor"' "$GORK_CITY_FILE"

tmux -L "$GORK_TMUX_SOCKET" new-session -d -s "$GORK_CITY" -n _placeholder
tmux -L "$GORK_TMUX_SOCKET" new-window -t "$GORK_CITY" -n curagent_BG-1 \
  'printf "idle-looking prompt\n> \nbg-shell-running\n"; sleep 3600'
sleep 0.3

out=$(gork send curagent_BG-1 "nudge" 2>&1); rc=$?
assert_exit 3 "$rc" "background-shell work -> mid-turn refuse (3)"
assert_contains "mid-turn" "$out" "reports busy"
