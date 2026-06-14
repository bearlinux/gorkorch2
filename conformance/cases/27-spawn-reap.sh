# 27-spawn-reap (§370): reap_placeholder removes the lazy placeholder once a real
# agent window exists.
export GORK_AUTOACCEPT_TIMEOUT=1
yq -i '.reap_placeholder = true' "$GORK_CITY_FILE"

gork spawn polecat RP-1 >/dev/null 2>&1
sleep 0.3
names=$(tmux -L "$GORK_TMUX_SOCKET" list-windows -t "$GORK_CITY" -F '#{window_name}' 2>/dev/null)
assert_contains "polecat_RP-1" "$names" "agent window present"
case "$names" in *_placeholder*) ph=present;; *) ph=gone;; esac
assert_eq "gone" "$ph" "placeholder window reaped"
