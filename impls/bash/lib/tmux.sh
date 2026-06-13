# lib/tmux.sh — tmux wrappers. The shared city session lives on a private socket
# ($GORK_TMUX_SOCKET) so tests don't collide with the operator's tmux. Source-once.
[[ -n "${_GORK_TMUX:-}" ]] && return 0; _GORK_TMUX=1

_t(){ tmux -L "${GORK_TMUX_SOCKET:-default}" "$@"; }

ensure_session(){
  _t has-session -t "$GORK_CITY" 2>/dev/null || _t new-session -d -s "$GORK_CITY" -n _placeholder
}

# index|name|pane_pid per live window (placeholder included; callers filter).
list_windows(){ _t list-windows -t "$GORK_CITY" -F '#{window_index}|#{window_name}|#{pane_pid}' 2>/dev/null; }

# Resolve the calling pane's window name via $TMUX_PANE. Uses plain tmux (the
# in-pane $TMUX points at the right server) so it works regardless of socket.
pane_window_name(){
  [[ -n "${TMUX_PANE:-}" ]] || return 1
  tmux display-message -p -t "$TMUX_PANE" '#{window_name}' 2>/dev/null
}
