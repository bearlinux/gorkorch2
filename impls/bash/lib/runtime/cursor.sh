# lib/runtime/cursor.sh — cursor adapter. Source-once.
# Prompt is delivered as a cursor rule (.cursor/rules/role.md, alwaysApply:true);
# launch the bare cursor-agent TUI (never -p/headless). (SPEC §3.3)
[[ -n "${_GORK_RT_CURSOR:-}" ]] && return 0; _GORK_RT_CURSOR=1

cursor_prompt_path(){ printf '%s/.cursor/rules/role.md' "$1"; }   # worktree

cursor_write_prompt(){
  local role=$1 roles_dir=$2 worktree=$3 path=$4 tmp
  mkdir -p "$(dirname "$path")"
  tmp=$(mktemp); compose_prompt "$role" "$roles_dir" "$worktree" "$tmp"
  { printf -- '---\nalwaysApply: true\n---\n\n'; cat "$tmp"; } > "$path"
  rm -f "$tmp"
}

cursor_build_argv(){
  local session=$1 prompt=$2 model=$3 bin
  bin=$(config_get '.runtimes.cursor.bin'); bin=${bin:-cursor-agent}
  RT_ARGV=("$bin")                       # bare TUI; prompt comes from the rule file
  [[ -n "$model" ]] && RT_ARGV+=(--model "$model")
  return 0
}

# Pre-trust the workspace (per-project marker; root overridable for tests).
cursor_post_spawn(){
  local session=$1 worktree=${2:-} root san
  root="${GORK_CURSOR_ROOT:-$HOME/.cursor}"
  san=$(printf '%s' "$worktree" | tr '/ ' '__')
  mkdir -p "$root/projects/$san" 2>/dev/null && : > "$root/projects/$san/.workspace-trusted" 2>/dev/null
  return 0
}
