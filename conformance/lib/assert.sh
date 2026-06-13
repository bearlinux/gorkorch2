# conformance/lib/assert.sh — TAP-ish assertions. Re-source per case to reset counters.
_FAIL=0; _N=0
_ok(){ _N=$((_N+1)); printf '  ok %d - %s\n' "$_N" "$1"; }
_no(){ _N=$((_N+1)); _FAIL=$((_FAIL+1)); printf '  not ok %d - %s\n' "$_N" "$1"; [[ -n "${2:-}" ]] && printf '    # %s\n' "$2"; return 0; }
assert_exit(){ [[ "$2" == "$1" ]] && _ok "$3" || _no "$3" "exit want=$1 got=$2"; }
assert_eq(){ [[ "$2" == "$1" ]] && _ok "$3" || _no "$3" "want=[$1] got=[$2]"; }
assert_contains(){ case "$2" in *"$1"*) _ok "$3";; *) _no "$3" "missing [$1] in output";; esac; }
assert_json(){ printf '%s' "$2" | jq -e "$1" >/dev/null 2>&1 && _ok "$3" || _no "$3" "jq filter failed: $1"; }
finish(){ printf '  # %d assertions, %d failures\n' "$_N" "$_FAIL"; [[ "$_FAIL" -eq 0 ]]; }
