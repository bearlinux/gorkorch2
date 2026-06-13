# commands/close.sh — close a window, removing its worktree first.
# Self-close (no arg) resolves via $TMUX_PANE and MUST chdir out of the worktree
# before `git worktree remove` (git refuses to remove the worktree you're in);
# remove-before-kill because self-close dies with its own pane. (SPEC §2.5)
source "$_here/lib/config.sh"
source "$_here/lib/naming.sh"
source "$_here/lib/tmux.sh"
source "$_here/lib/git.sh"

cmd_close(){
  require_cmd tmux; require_cmd git
  local target=${1:-}

  local win rc=0
  if [[ -n "$target" ]]; then
    win=$(resolve_window "$target") || rc=$?
    if [[ $rc -eq 4 ]]; then die "$EXIT_NOTFOUND" "session not found: $target"; fi
    if [[ $rc -ne 0 ]]; then die "$EXIT_REFUSED" "ambiguous target: $target"; fi
  else
    win=$(pane_window_name 2>/dev/null) || true
    [[ -n "$win" && "$win" == *_* ]] || die "$EXIT_REFUSED" "cannot self-resolve calling window (\$TMUX_PANE)"
  fi

  local role _slug; read -r role _slug <<<"$(parse_session "$win")"
  local persistent; persistent=$(config_get ".roles.\"$role\".persistent")

  local city_dir worktree repo mirror
  city_dir=${GORK_CITY_DIR:-$(expand_tilde "$(config_get .city_dir)")}
  worktree="$city_dir/worktrees/$win"
  repo=$(config_get .default_repo); mirror=$(mirror_path "$repo")

  # chdir out so a self-close isn't standing inside the worktree being removed.
  cd "${city_dir:-/}" 2>/dev/null || cd /

  # Remove the worktree BEFORE killing the pane (close dies with its own pane on
  # self-close). Ephemeral roles' worktrees go; persistent roles keep theirs.
  if [[ "$persistent" != "true" ]]; then
    worktree_remove "$mirror" force "$worktree"
  fi
  kill_window "$win"
  return 0
}
