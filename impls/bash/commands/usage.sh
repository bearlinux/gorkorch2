# commands/usage.sh — probe Claude /usage in a throwaway tmux window; emit
# single-line JSON of 5-hour + weekly remaining percentages. (SPEC §2.6)
source "$_here/lib/config.sh"
source "$_here/lib/tmux.sh"

cmd_usage(){
  require_cmd tmux
  local timeout=10
  while [[ $# -gt 0 ]]; do case "$1" in --timeout) timeout=$2; shift 2;; *) shift;; esac; done

  local bin; bin=$(config_get '.runtimes.claude-code.bin'); bin=${bin:-claude}
  ensure_session
  local w="_usage_probe_$$"
  _t new-window -d -t "$GORK_CITY" -n "$w" "$bin usage" \
    || die "$EXIT_REFUSED" "couldn't launch claude for /usage probe"

  local i cap=""
  for (( i=0; i<timeout*5; i++ )); do
    cap=$(capture_pane "$w" || true)
    case "$cap" in *"5-hour"*|*"5h"*) break;; esac
    sleep 0.2
  done
  cap=$(capture_pane "$w" || true)
  kill_window "$w"

  [[ -n "$cap" ]] || die "$EXIT_REFUSED" "couldn't reach Claude (no /usage output)"
  local five week
  five=$(printf '%s\n' "$cap" | grep -oE '5-?h(our)?[^%]*%' | grep -oE '[0-9]+%' | tr -d '%' | head -1)
  week=$(printf '%s\n' "$cap" | grep -oE '[Ww]eek(ly)?[^%]*%' | grep -oE '[0-9]+%' | tr -d '%' | head -1)
  [[ -n "$five" && -n "$week" ]] || die "$EXIT_GENERIC" "/usage format not recognized"
  printf '{"five_hour_remaining_pct":%d,"weekly_remaining_pct":%d}\n' "$five" "$week"
}
