# lib/prompt.sh — system-prompt composition by plain concatenation of the
# configured layer files (default order user -> city -> role -> rig/repo),
# blank-line joined, no templating. (SPEC §3.2) Source-once.
[[ -n "${_GORK_PROMPT:-}" ]] && return 0; _GORK_PROMPT=1

# Resolve a layer name to a single file path (which may not exist).
layer_path(){
  local name=$1 role=$2 roles_dir=$3 worktree=$4 p
  case "$name" in
    role) printf '%s/%s/agents.md' "$roles_dir" "$role";;
    repo) printf '%s/AGENTS.md' "$worktree";;
    user) p=$(config_get '.layer_files.user'); [[ -n "$p" ]] && expand_tilde "$p" || printf '%s/user.agents.md' "$HOME/.config/gork";;
    city) p=$(config_get '.layer_files.city'); [[ -n "$p" ]] && expand_tilde "$p" || printf '%s/city.agents.md' "${GORK_CITY_DIR:-.}";;
    *)    p=$(config_get ".layer_files.$name"); [[ -n "$p" ]] && expand_tilde "$p";;
  esac
}

# Print "name|path|yes|no" per configured layer (for --dry-run).
compose_plan(){
  local role=$1 roles_dir=$2 worktree=$3 name path
  while read -r name; do
    [[ -z "$name" ]] && continue
    path=$(layer_path "$name" "$role" "$roles_dir" "$worktree")
    if [[ -n "$path" && -f "$path" ]]; then printf '    %s|%s|yes\n' "$name" "$path"
    else printf '    %s|%s|no\n' "$name" "${path:-<none>}"; fi
  done < <(config_list '.layers')
}

# Concatenate present layers (blank-line joined) into out_path. Absent layers
# are skipped silently.
compose_prompt(){
  local role=$1 roles_dir=$2 worktree=$3 out=$4 name path first=1
  mkdir -p "$(dirname "$out")"; : > "$out"
  while read -r name; do
    [[ -z "$name" ]] && continue
    path=$(layer_path "$name" "$role" "$roles_dir" "$worktree")
    [[ -n "$path" && -f "$path" ]] || continue
    [[ $first -eq 1 ]] || printf '\n' >> "$out"
    first=0
    cat "$path" >> "$out"
  done < <(config_list '.layers')
}
