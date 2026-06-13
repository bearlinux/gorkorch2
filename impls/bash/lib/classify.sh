# lib/classify.sh — runtime-aware pane state. Source-once.
# Returns 'running' (mid-turn) or 'idle'. End-of-turn / waiting footers count as
# idle even if an activity verb appears earlier in the buffer (idle patterns are
# tested before mid-turn patterns). (SPEC §2.7, §2.2)
[[ -n "${_GORK_CLASSIFY:-}" ]] && return 0; _GORK_CLASSIFY=1

pane_state(){
  local session=$1 runtime=${2:-} cap p
  [[ -n "$runtime" ]] || runtime=$(config_get .default_runtime)
  cap=$(capture_pane "$session" || true)
  [[ -n "$cap" ]] || { printf 'idle'; return 0; }
  while read -r p; do
    [[ -z "$p" ]] && continue
    case "$cap" in *"$p"*) printf 'idle'; return 0;; esac
  done < <(config_list ".runtimes.\"$runtime\".idle_patterns")
  while read -r p; do
    [[ -z "$p" ]] && continue
    case "$cap" in *"$p"*) printf 'running'; return 0;; esac
  done < <(config_list ".runtimes.\"$runtime\".midturn_patterns")
  printf 'idle'; return 0
}
