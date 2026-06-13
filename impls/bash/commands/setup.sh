# commands/setup.sh — provision a city: deploy example configs/roles, set up the
# repo mirror, optionally register city/rig. Idempotent. (SPEC §2.9)
source "$_here/lib/config.sh"
source "$_here/lib/git.sh"

cmd_setup(){
  local do_city=0 do_rig=0 runtime="" model=""
  while [[ $# -gt 0 ]]; do
    case "$1" in
      --city) do_city=1; shift;;
      --rig) do_rig=1; shift;;
      --runtime) runtime=$2; shift 2;;
      --model) model=$2; shift 2;;
      *) shift;;
    esac
  done

  command -v gork >/dev/null 2>&1 || warn "gork is not on PATH"

  local city_dir; city_dir=${GORK_CITY_DIR:-$(expand_tilde "$(config_get .city_dir)")}
  [[ -n "$city_dir" ]] || city_dir="$HOME/.local/share/gork"
  mkdir -p "$city_dir/mirrors" "$city_dir/worktrees" "$city_dir/roles"

  cp -n "$_here/config/city.example.yaml" "$city_dir/city.example.yaml" 2>/dev/null || true
  cp -n "$_here/config/rig.example.yaml"  "$city_dir/rig.example.yaml"  2>/dev/null || true
  cp -rn "$_here/config/roles/." "$city_dir/roles/" 2>/dev/null || true

  local repo main; repo=$(config_get .default_repo)
  if [[ -n "$repo" ]]; then
    main=$(expand_tilde "$(config_get ".repos.\"$repo\".path")")
    [[ -n "$main" && -d "$main" ]] && ensure_mirror "$repo" "$main" >/dev/null
  fi

  [[ $do_city -eq 1 ]] && warn "city registration into XDG config is optional; edit city.example.yaml and place it at \$GORK_CONFIG"
  [[ $do_rig  -eq 1 ]] && warn "rig registration is optional; add the repo under .repos in your city config"

  printf 'gork: setup complete in %s\n' "$city_dir" >&2
  return 0
}
