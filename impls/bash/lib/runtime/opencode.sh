# lib/runtime/opencode.sh — opencode adapter. Source-once.
# Prompt is delivered as a generated agent definition (.opencode/agents/<role>.md)
# plus an opencode.json (permission.question: deny + external dir allowlist);
# launch `opencode --agent <role>` (no skip-permissions flag). (SPEC §3.3)
[[ -n "${_GORK_RT_OC:-}" ]] && return 0; _GORK_RT_OC=1

oc_prompt_path(){
  local wt=$1 sess role; sess=$(basename "$wt"); role=${sess%%_*}
  printf '%s/.opencode/agents/%s.md' "$wt" "$role"
}

oc_write_prompt(){
  local role=$1 roles_dir=$2 worktree=$3 path=$4
  mkdir -p "$(dirname "$path")"
  compose_prompt "$role" "$roles_dir" "$worktree" "$path"
  cat > "$worktree/opencode.json" <<'JSON'
{
  "permission": { "question": "deny" },
  "external_directory": []
}
JSON
}

oc_build_argv(){
  local session=$1 prompt=$2 model=$3 bin role
  bin=$(config_get '.runtimes.opencode.bin'); bin=${bin:-opencode}
  role=${session%%_*}
  RT_ARGV=("$bin" --agent "$role")
  [[ -n "$model" ]] && RT_ARGV+=(--model "$model")
  return 0
}
