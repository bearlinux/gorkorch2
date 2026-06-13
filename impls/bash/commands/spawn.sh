# commands/spawn.sh — create a worktree + tmux window + runtime session.
source "$_here/lib/config.sh"
source "$_here/lib/naming.sh"
source "$_here/lib/tmux.sh"
source "$_here/lib/git.sh"
source "$_here/lib/prompt.sh"

# --- runtime adapter dispatch (filename uses '_', fn prefix per runtime) ---
_rt_file(){ printf '%s' "${1//-/_}"; }
_rt_pfx(){ case "$1" in claude-code) printf cc;; cursor) printf cursor;; opencode) printf oc;; *) printf '%s' "${1//-/_}";; esac; }
_rt_source(){ source "$_here/lib/runtime/$(_rt_file "$1").sh"; }
_rt_prompt_path(){ "$(_rt_pfx "$1")_prompt_path" "$2"; }
_rt_build_argv(){ "$(_rt_pfx "$1")_build_argv" "$2" "$3" "$4"; }
_rt_env(){ local f="$(_rt_pfx "$1")_env"; declare -F "$f" >/dev/null && "$f" "$2" || true; }
_rt_post_spawn(){ local f="$(_rt_pfx "$1")_post_spawn"; declare -F "$f" >/dev/null && "$f" "$2" "$3" || true; }
# Per-runtime prompt delivery (file format/frontmatter differs; SPEC §3.3).
# Falls back to plain concatenation when the adapter has no special format.
_rt_write_prompt(){
  local f="$(_rt_pfx "$1")_write_prompt"
  if declare -F "$f" >/dev/null; then "$f" "$2" "$3" "$4" "$5"; else compose_prompt "$2" "$3" "$4" "$5"; fi
}

cmd_spawn(){
  require_cmd git; require_cmd tmux

  local role=${1:-}; local slug_in=${2:-}
  [[ -n "$role" && -n "$slug_in" ]] || die "$EXIT_GENERIC" "usage: gork spawn <role> <slug>"
  shift 2 || true
  [[ "$role" == *_* ]] || true
  [[ "$role" == *_* ]] && die "$EXIT_GENERIC" "role name must not contain '_': $role"

  local cli_repo="" cli_branch="" cli_first="" cli_roles_dir="" cli_runtime="" cli_model=""
  local dry=0 reuse=0 switch=0 input_wait=""
  local -a cli_envs=()
  while [[ $# -gt 0 ]]; do
    case "$1" in
      --repo) cli_repo=$2; shift 2;;
      --branch) cli_branch=$2; shift 2;;
      --first-action) cli_first=$2; shift 2;;
      --roles-dir) cli_roles_dir=$2; shift 2;;
      --runtime) cli_runtime=$2; shift 2;;
      --model) cli_model=$2; shift 2;;
      --input-wait-timeout) input_wait=$2; shift 2;;
      --env) cli_envs+=("$2"); shift 2;;
      --switch) switch=1; shift;;
      --dry-run) dry=1; shift;;
      --reuse-worktree) reuse=1; shift;;
      *) die "$EXIT_GENERIC" "unknown spawn option: $1";;
    esac
  done

  local slug session; slug=$(normalize_slug "$role" "$slug_in"); session=$(session_name "$role" "$slug")

  # Resolve deployment values (cli > config > default).
  local repo repo_path main branch runtime model first_turn roles_dir city_dir worktree
  repo=$(resolve "$cli_repo" '.default_repo' '')
  [[ -n "$repo" ]] || die "$EXIT_GENERIC" "no repo: pass --repo or set .default_repo"
  repo_path=$(config_get ".repos.\"$repo\".path"); main=$(expand_tilde "$repo_path")
  [[ -n "$main" ]] || die "$EXIT_GENERIC" "repo path unknown for: $repo"
  branch=$(resolve "$cli_branch" ".repos.\"$repo\".default_branch" master)
  runtime=$(resolve "$cli_runtime" ".roles.\"$role\".runtime" "$(config_get .default_runtime)")
  [[ -n "$runtime" ]] || runtime=$(config_get .fallback_runtime)
  local model_in=$cli_model
  [[ -z "$model_in" ]] && model_in=$(config_get ".roles.\"$role\".model")
  if [[ -n "$model_in" ]]; then local r; r=$(config_get ".models.\"$model_in\""); model=${r:-$model_in}; else model=""; fi
  first_turn=$cli_first
  [[ -z "$first_turn" ]] && first_turn=$(config_get ".roles.\"$role\".first_turn")
  [[ -z "$first_turn" ]] && first_turn="Follow your role prompt."
  roles_dir=${cli_roles_dir:-$_here/config/roles}
  city_dir=${GORK_CITY_DIR:-$(expand_tilde "$(config_get .city_dir)")}
  worktree="$city_dir/worktrees/$session"

  _rt_source "$runtime" || die "$EXIT_GENERIC" "unknown runtime: $runtime"
  local prompt_path; prompt_path=$(_rt_prompt_path "$runtime" "$worktree")

  # --- collision checks (no session side effects, so --dry-run stays clean) ---
  if window_exists "$session"; then die "$EXIT_GENERIC" "tmux window already exists: $session"; fi
  if [[ -d "$worktree" && $reuse -eq 0 ]]; then die "$EXIT_GENERIC" "worktree exists (use --reuse-worktree): $worktree"; fi

  # --- dry-run: print the plan, touch nothing ---
  if [[ $dry -eq 1 ]]; then
    printf 'plan: spawn %s %s\n' "$role" "$slug"
    printf '  session:    %s\n' "$session"
    printf '  repo:       %s (%s)\n' "$repo" "$main"
    printf '  branch:     %s\n' "$branch"
    printf '  worktree:   %s\n' "$worktree"
    printf '  runtime:    %s\n' "$runtime"
    printf '  model:      %s\n' "${model:-(default)}"
    printf '  first turn: %s\n' "$first_turn"
    printf '  env:        AGENT_ROLE=%s AGENT_SLUG=%s AGENT_SESSION=%s AGENT_CITY=%s\n' \
      "$role" "$slug" "$session" "${GORK_CITY:-}"
    printf '  prompt (%s):\n' "$prompt_path"
    printf '  prompt layers:\n'
    compose_plan "$role" "$roles_dir" "$worktree"
    return 0
  fi

  # --- create worktree (or reuse) ---
  local mirror; mirror=$(ensure_mirror "$repo" "$main")
  ff_check "$mirror"
  if [[ $reuse -eq 1 ]]; then
    [[ -d "$worktree" ]] || die "$EXIT_GENERIC" "no worktree to reuse: $worktree"
  else
    worktree_add_detached "$mirror" "$worktree" "$branch" \
      || { rm -rf "$worktree" 2>/dev/null; die "$EXIT_GENERIC" "worktree creation failed"; }
  fi

  # --- compose prompt (runtime decides file format/location) ---
  _rt_write_prompt "$runtime" "$role" "$roles_dir" "$worktree" "$prompt_path"

  # --- build window: identity env + adapter env + cli env, then runtime argv ---
  ensure_session
  local -a nw=(new-window -d -t "$GORK_CITY" -n "$session" -c "$worktree")
  nw+=(-e "AGENT_ROLE=$role" -e "AGENT_SLUG=$slug" -e "AGENT_SESSION=$session" -e "AGENT_CITY=${GORK_CITY:-}")
  local kv
  while IFS= read -r kv; do [[ -n "$kv" ]] && nw+=(-e "$kv"); done < <(_rt_env "$runtime" "$worktree")
  local e; for e in "${cli_envs[@]:-}"; do [[ -n "$e" ]] && nw+=(-e "$e"); done

  RT_ARGV=(); _rt_build_argv "$runtime" "$session" "$prompt_path" "$model"
  local cmdstr; cmdstr=$(printf '%q ' "${RT_ARGV[@]}")
  nw+=("$cmdstr")

  # Enforce the tmux command-arg length limit (deliver prompt by file, not argv).
  local total=0 a; for a in "${nw[@]}"; do total=$(( total + ${#a} + 1 )); done
  (( total > ${TMUX_COMMAND_MAX_BYTES:-8192} )) \
    && die "$EXIT_GENERIC" "tmux new-window command too long ($total bytes); reduce env/args"

  _t "${nw[@]}" || { worktree_remove "$mirror" "" "$worktree"; die "$EXIT_GENERIC" "tmux new-window failed"; }

  # --- post-spawn: in-pane trust, then deliver the first turn ---
  _rt_post_spawn "$runtime" "$session" "$worktree"
  paste_inject "$session" "$first_turn"

  [[ $switch -eq 1 ]] && _t select-window -t "$session" 2>/dev/null || true
  return 0
}
