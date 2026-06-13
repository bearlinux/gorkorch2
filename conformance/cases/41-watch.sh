# 41-watch: missing-at-first-poll / --reap on idle / exit-on-vanish.
tmux -L "$GORK_TMUX_SOCKET" new-session -d -s "$GORK_CITY" -n _placeholder

out=$(gork watch --interval 0.2 polecat_NONE 2>&1); rc=$?
assert_exit 4 "$rc" "watch missing-at-first-poll exits 4"

tmux -L "$GORK_TMUX_SOCKET" new-window -t "$GORK_CITY" -n polecat_RP 'gork-stub-runtime idle'
sleep 0.3
out=$(gork watch --interval 0.2 --idle-threshold 2 --reap polecat_RP 2>&1); rc=$?
assert_exit 0 "$rc" "watch --reap exits 0 at idle threshold"
names=$(tmux -L "$GORK_TMUX_SOCKET" list-windows -t "$GORK_CITY" -F '#{window_name}' 2>/dev/null)
case "$names" in *polecat_RP*) reaped=no;; *) reaped=yes;; esac
assert_eq "yes" "$reaped" "idle window reaped"

# exits 0 when the window vanishes out from under it
tmux -L "$GORK_TMUX_SOCKET" new-window -t "$GORK_CITY" -n polecat_VAN 'gork-stub-runtime idle'
sleep 0.3
( gork watch --interval 0.2 polecat_VAN >/dev/null 2>&1; echo $? > "$HARNESS_TMP/wrc" ) &
wpid=$!
sleep 0.5
tmux -L "$GORK_TMUX_SOCKET" kill-window -t polecat_VAN
wait "$wpid" 2>/dev/null
assert_eq "0" "$(cat "$HARNESS_TMP/wrc" 2>/dev/null)" "watch exits 0 when window vanishes"
