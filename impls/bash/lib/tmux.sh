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

# Deliver text as a literal paste then a SEPARATE Enter (bracketed paste
# absorbs an inline Enter). (SPEC §2.1)
paste_inject(){
  local target=$1 text=$2
  _t send-keys -t "$target" -l -- "$text"
  sleep 0.05
  _t send-keys -t "$target" Enter
}

window_exists(){ _t list-windows -t "$GORK_CITY" -F '#{window_name}' 2>/dev/null | grep -qxF "$1"; }
kill_window(){ _t kill-window -t "$1" 2>/dev/null; }
capture_pane(){ _t capture-pane -t "$1" -p 2>/dev/null; }

# Resolve a query to exactly one live window name. return 4=none, 3=ambiguous.
resolve_window(){
  local q=$1 names n
  names=$(_t list-windows -t "$GORK_CITY" -F '#{window_name}' 2>/dev/null | grep -xF -- "$q" || true)
  n=$(printf '%s' "$names" | grep -c . || true)
  [[ "$n" -eq 0 ]] && return 4
  [[ "$n" -gt 1 ]] && return 3
  printf '%s' "$names"; return 0
}
