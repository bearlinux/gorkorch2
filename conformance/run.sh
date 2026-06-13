#!/usr/bin/env bash
# Black-box conformance runner. Runs each cases/*.sh against the impl-under-test
# (default: the bash impl; pass a path to any `gork` binary to test Go/Java).
set -uo pipefail
ROOT=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd)
IMPL_BIN=${1:-$ROOT/impls/bash/bin/gork}
[[ -x "$IMPL_BIN" ]] || { echo "conformance: impl not executable: $IMPL_BIN" >&2; exit 2; }
export ROOT IMPL_BIN

source "$ROOT/conformance/lib/assert.sh"
source "$ROOT/conformance/lib/harness.sh"

fails=0; total=0
for c in "$ROOT"/conformance/cases/*.sh; do
  [[ -e "$c" ]] || continue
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
