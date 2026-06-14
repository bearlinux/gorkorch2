#!/usr/bin/env bash
# Black-box conformance runner. Runs each cases/*.sh against the impl-under-test
# (default: the bash impl; pass a path to any `gork` binary to test Go/Java).
set -uo pipefail
ROOT=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd)
IMPL_BIN=${1:-$ROOT/impls/bash/gork}
CASE_FILTER=${2:-}   # optional space-separated tokens; a case runs if its name contains any
[[ -x "$IMPL_BIN" ]] || { echo "conformance: impl not executable: $IMPL_BIN" >&2; exit 2; }
# Absolutize: the harness symlinks IMPL_BIN into a throwaway $bindir, so a
# relative path would dangle there and silently fall back to a system gork on PATH.
[[ "$IMPL_BIN" = /* ]] || IMPL_BIN="$(cd -- "$(dirname -- "$IMPL_BIN")" && pwd)/$(basename -- "$IMPL_BIN")"
export ROOT IMPL_BIN

source "$ROOT/conformance/lib/assert.sh"
source "$ROOT/conformance/lib/harness.sh"

fails=0; total=0
for c in "$ROOT"/conformance/cases/*.sh; do
  [[ -e "$c" ]] || continue
  if [[ -n "$CASE_FILTER" ]]; then
    keep=0; for tok in $CASE_FILTER; do [[ "$(basename "$c")" == *"$tok"* ]] && keep=1; done
    [[ $keep -eq 1 ]] || continue
  fi
  total=$((total+1))
  echo "# === $(basename "$c") ==="
  if ( harness_up; source "$ROOT/conformance/lib/assert.sh"; source "$c"; finish ); then
    :
  else
    fails=$((fails+1))
  fi
done
echo "# ===== $((total-fails))/$total cases passed ====="
[[ "$fails" -eq 0 ]]
