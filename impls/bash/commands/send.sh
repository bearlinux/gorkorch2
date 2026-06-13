# commands/send.sh — deliver a prompt to a running session via paste-inject.
source "$_here/lib/config.sh"
source "$_here/lib/naming.sh"
source "$_here/lib/tmux.sh"
source "$_here/lib/classify.sh"

cmd_send(){
  require_cmd tmux
  local force=0; local -a pos=()
  while [[ $# -gt 0 ]]; do
    case "$1" in
      --force-mid-turn) force=1; shift;;
      --) shift; while [[ $# -gt 0 ]]; do pos+=("$1"); shift; done;;
      -*) die "$EXIT_GENERIC" "unknown send option: $1";;
      *) pos+=("$1"); shift;;
    esac
  done
  local session=${pos[0]:-} text=${pos[1]:-}
  [[ -n "$session" && -n "$text" ]] || die "$EXIT_GENERIC" "usage: gork send <session> <text>"

  local win rc=0; win=$(resolve_window "$session") || rc=$?
  if [[ $rc -ne 0 ]]; then die "$EXIT_NOTFOUND" "session not found or ambiguous: $session"; fi

  local role _slug runtime
  read -r role _slug <<<"$(parse_session "$win")"
  runtime=$(config_get ".roles.\"$role\".runtime"); [[ -n "$runtime" ]] || runtime=$(config_get .default_runtime)

  if [[ $force -eq 0 && "$(pane_state "$win" "$runtime")" == running ]]; then
    local snip; snip=$(capture_pane "$win" | tr -s '\n' ' ' | tail -c 80)
    die "$EXIT_REFUSED" "refused: $win is mid-turn ($snip); use --force-mid-turn"
  fi

  paste_inject "$win" "$text"
}
