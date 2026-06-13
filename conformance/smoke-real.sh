#!/usr/bin/env bash
# Manual real-spawn smoke. NOT part of conformance/run.sh: it spawns a LIVE
# runtime and consumes real model usage. Run by hand against a real config.
#
# Requires:
#   - GORK_CONFIG pointing at a real city.yaml whose default_repo path exists
#   - the chosen runtime's binary on PATH (claude / cursor-agent / opencode)
#
# Usage:
#   GORK_CONFIG=~/.config/gork/city.yaml conformance/smoke-real.sh \
#     [--runtime claude-code|cursor|opencode] [--role polecat] [--slug SMOKE-1]
set -uo pipefail
ROOT=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd)
GORK="${GORK_BIN:-$ROOT/impls/bash/bin/gork}"

runtime=claude-code; role=polecat; slug="SMOKE-$$"
while [[ $# -gt 0 ]]; do
  case "$1" in
    --runtime) runtime=$2; shift 2;;
    --role) role=$2; shift 2;;
    --slug) slug=$2; shift 2;;
    *) echo "unknown arg: $1" >&2; exit 2;;
  esac
done
session="${role}_${slug}"

echo "== spawning $session on $runtime =="
"$GORK" spawn "$role" "$slug" --runtime "$runtime" \
  --first-action "Reply with the single word READY, then run: gork close" \
  || { echo "spawn failed"; exit 1; }

echo "== spawned; pausing for the runtime to come up =="
sleep 8
"$GORK" list --output json

echo "== watching for idle, then reaping (proves classify + close on a live pane) =="
"$GORK" watch --interval 3 --idle-threshold 3 --reap "$session"
echo "== smoke complete: $session reaped =="
