# lib/core.sh — shared primitives. Source-once.
[[ -n "${_GORK_CORE:-}" ]] && return 0; _GORK_CORE=1
set -o pipefail

# Bash version guard (macOS ships 3.2; we require associative arrays).
if (( BASH_VERSINFO[0] < 4 )); then
  printf 'gork: requires bash >= 4 (found %s). On macOS: brew install bash.\n' \
    "${BASH_VERSION}" >&2
  exit 2
fi

# Exit codes (SPEC §2/§4). 1 is reserved and never assigned.
readonly EXIT_OK=0 EXIT_GENERIC=2 EXIT_REFUSED=3 EXIT_NOTFOUND=4 EXIT_DRIFT=5

warn() { printf 'gork: %s\n' "$*" >&2; }                 # human prose -> stderr
log()  { [[ -n "${GORK_DEBUG:-}" ]] && printf 'gork: %s\n' "$*" >&2; return 0; }
die()  { local code=$1; shift; warn "$*"; exit "$code"; }

require_cmd() { command -v "$1" >/dev/null 2>&1 || die "$EXIT_GENERIC" "missing required tool: $1"; }

# Minimal JSON string escaping for hand-built output (backslash + double-quote).
json_escape() { local s=$1; s=${s//\\/\\\\}; s=${s//\"/\\\"}; printf '%s' "$s"; }
