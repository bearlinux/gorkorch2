# commands/watch.sh — block-poll list for one window; a foreground building
# block, never a daemon. Idle after K consecutive idle polls; --reap closes at
# the threshold (gork close semantics, so persistent rules apply). (SPEC §2.7)
source "$_here/lib/config.sh"
source "$_here/lib/naming.sh"
source "$_here/lib/tmux.sh"
source "$_here/lib/classify.sh"
source "$_here/commands/close.sh"   # reuse cmd_close for --reap

cmd_watch(){
  require_cmd tmux
  local interval=5 threshold=3 reap=0 win=""
  while [[ $# -gt 0 ]]; do
    case "$1" in
      --interval) interval=$2; shift 2;;
      --idle-threshold) threshold=$2; shift 2;;
      --reap) reap=1; shift;;
      -*) die "$EXIT_GENERIC" "unknown watch option: $1";;
      *) win=$1; shift;;
    esac
  done
  [[ -n "$win" ]] || die "$EXIT_GENERIC" "usage: gork watch <window>"
  window_exists "$win" || die "$EXIT_NOTFOUND" "window not found at first poll: $win"

  local role _slug runtime; read -r role _slug <<<"$(parse_session "$win")"
  runtime=$(config_get ".roles.\"$role\".runtime"); [[ -n "$runtime" ]] || runtime=$(config_get .default_runtime)

  local idle=0
  while :; do
    window_exists "$win" || return 0                # disappeared (or reaped elsewhere)
    if [[ "$(pane_state "$win" "$runtime")" == idle ]]; then idle=$((idle+1)); else idle=0; fi
    if [[ $reap -eq 1 && $idle -ge $threshold ]]; then
      cmd_close "$win"
      return 0
    fi
    sleep "$interval"
  done
}
