# commands/kill.sh — tear down a window and remove its worktree.
source "$_here/lib/config.sh"
source "$_here/lib/naming.sh"
source "$_here/lib/tmux.sh"
source "$_here/lib/git.sh"

cmd_kill(){
  require_cmd tmux; require_cmd git
  local force=0 all_stopped=0 cli_repo="" target=""
  while [[ $# -gt 0 ]]; do
    case "$1" in
      --force) force=1; shift;;
      --all-stopped) all_stopped=1; shift;;
      --repo) cli_repo=$2; shift 2;;
      -*) die "$EXIT_GENERIC" "unknown kill option: $1";;
      *) target=$1; shift;;
    esac
  done

  local repo mirror city_dir
  repo=$(resolve "$cli_repo" .default_repo ""); mirror=$(mirror_path "$repo")
  city_dir=${GORK_CITY_DIR:-$(expand_tilde "$(config_get .city_dir)")}

  if [[ $all_stopped -eq 1 ]]; then
    local name dead
    while IFS='|' read -r name dead; do
      [[ -z "$name" || "$name" == "_placeholder" ]] && continue
      [[ "$dead" == "1" ]] || continue
      worktree_remove "$mirror" force "$city_dir/worktrees/$name"
      kill_window "$name"
    done < <(_t list-windows -t "$GORK_CITY" -F '#{window_name}|#{pane_dead}' 2>/dev/null)
    return 0
  fi

  [[ -n "$target" ]] || die "$EXIT_GENERIC" "usage: gork kill <session> | --all-stopped"
  local win rc=0; win=$(resolve_window "$target") || rc=$?
  [[ $rc -eq 4 ]] && die "$EXIT_NOTFOUND" "session not found: $target"
  [[ $rc -ne 0 ]] && die "$EXIT_GENERIC" "ambiguous target: $target"

  local wt="$city_dir/worktrees/$win"
  if [[ $force -eq 0 ]] && is_dirty "$wt"; then
    die "$EXIT_REFUSED" "refused: $win worktree has uncommitted work; use --force"
  fi
  worktree_remove "$mirror" force "$wt"
  kill_window "$win"
  return 0
}
