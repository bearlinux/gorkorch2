# commands/list.sh — list live agent windows in the shared city session.
source "$_here/lib/config.sh"
source "$_here/lib/tmux.sh"

cmd_list(){
  require_cmd tmux
  local output=table
  while [[ $# -gt 0 ]]; do
    case "$1" in
      --output) output=${2:-table}; shift 2;;
      --output=*) output=${1#*=}; shift;;
      *) shift;;
    esac
  done

  local session=${GORK_CITY:-$(config_get .city)}
  local rows; rows=$(list_windows || true)

  if [[ "$output" == json ]]; then
    local items="" first=1 idx name pid
    while IFS='|' read -r idx name pid; do
      [[ -z "$idx" ]] && continue
      [[ "$name" == "_placeholder" ]] && continue
      [[ $first -eq 1 ]] || items+=","
      first=0
      items+=$(printf '{"index":%d,"name":"%s","pid":%d}' "$idx" "$(json_escape "$name")" "${pid:-0}")
    done <<< "$rows"
    printf '{"session":"%s","windows":[%s]}\n' "$(json_escape "$session")" "$items"
  else
    printf 'session: %s\n' "$session"
    while IFS='|' read -r idx name pid; do
      [[ -z "$idx" ]] && continue
      [[ "$name" == "_placeholder" ]] && continue
      printf '  %-3s %-24s (pid %s)\n' "$idx" "$name" "$pid"
    done <<< "$rows"
  fi
}
