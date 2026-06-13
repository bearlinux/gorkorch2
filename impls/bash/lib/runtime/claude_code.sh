# lib/runtime/claude_code.sh — claude-code adapter. Source-once.
# No ~/.claude.json mutation (removed from SPEC): trust is handled in-pane by
# cc_post_spawn auto-accepting the bypass-permissions dialog.
[[ -n "${_GORK_RT_CC:-}" ]] && return 0; _GORK_RT_CC=1

cc_prompt_path(){ printf '%s/.gorkorch/.spawn/system-prompt.md' "$1"; }   # worktree

# Build RT_ARGV (global). Launch binary from config (.runtimes.claude-code.bin),
# default 'claude'. First turn is delivered by paste-inject (SPEC §2.1), not argv.
cc_build_argv(){
  local session=$1 prompt=$2 model=$3 bin settings
  bin=$(config_get '.runtimes.claude-code.bin'); bin=${bin:-claude}
  settings=$(config_get '.runtimes.claude-code.settings')
  RT_ARGV=("$bin" --dangerously-skip-permissions --disallowedTools AskUserQuestion)
  [[ -n "$settings" ]] && RT_ARGV+=(--settings "$(expand_tilde "$settings")")
  RT_ARGV+=(--name "$session" --append-system-prompt-file "$prompt")
  [[ -n "$model" ]] && RT_ARGV+=(--model "$model")
  return 0   # never let the trailing [[ ]] && ... leak a nonzero status under set -e
}

# Extra window env: keep cross-pane capture from misreading ghost-text. (SPEC)
cc_env(){ printf 'CLAUDE_CODE_ENABLE_PROMPT_SUGGESTION=false\n'; }

# Poll the pane for the bypass-permissions dialog and auto-accept; fail open
# with a WARN on timeout. Timeout overridable for tests via env.
cc_post_spawn(){
  local session=$1 timeout=${GORK_AUTOACCEPT_TIMEOUT:-15} i iters cap
  iters=$(( timeout * 5 ))
  for (( i=0; i<iters; i++ )); do
    cap=$(_t capture-pane -t "$session" -p 2>/dev/null || true)
    case "$cap" in
      *"bypass permissions"*|*"Bypass Permissions"*|*"Do you want to proceed"*)
        _t send-keys -t "$session" '2' Enter 2>/dev/null; return 0;;
    esac
    sleep 0.2
  done
  warn "claude bypass-permissions dialog not seen within ${timeout}s (continuing)"
  return 0
}
