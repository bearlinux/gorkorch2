# commands/whoami.sh — print the calling session's identity.
source "$_here/lib/config.sh"
source "$_here/lib/naming.sh"
source "$_here/lib/tmux.sh"

cmd_whoami(){
  local output=table
  while [[ $# -gt 0 ]]; do
    case "$1" in
      --output) output=${2:-table}; shift 2;;
      --output=*) output=${1#*=}; shift;;
      *) shift;;
    esac
  done

  local role slug session city
  if [[ -n "${AGENT_ROLE:-}" && -n "${AGENT_SLUG:-}" ]]; then
    role=$AGENT_ROLE; slug=$AGENT_SLUG
    session=${AGENT_SESSION:-$(session_name "$role" "$slug")}
    city=${AGENT_CITY:-${GORK_CITY:-}}
  else
    local wname; wname=$(pane_window_name 2>/dev/null) || true
    [[ -z "$wname" || "$wname" != *_* ]] && die "$EXIT_NOTFOUND" "not inside a managed agent window"
    read -r role slug <<<"$(parse_session "$wname")"
    session=$wname; city=${GORK_CITY:-$(config_get .city)}
  fi

  if [[ "$output" == json ]]; then
    printf '{"role":"%s","slug":"%s","session":"%s","city":"%s"}\n' \
      "$(json_escape "$role")" "$(json_escape "$slug")" \
      "$(json_escape "$session")" "$(json_escape "$city")"
  else
    printf 'role=%s slug=%s session=%s city=%s\n' "$role" "$slug" "$session" "$city"
  fi
}
