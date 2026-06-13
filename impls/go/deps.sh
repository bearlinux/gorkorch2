#!/usr/bin/env bash
# Lightweight dependency check for gork-go. Modules are pinned in go.mod;
# `check` lists available updates ([brackets] = newer exists), `update` bumps.
set -euo pipefail
DIR=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)
cd "$DIR"
case "${1:-check}" in
  check)  echo "deps (a [v..] in brackets means a newer version is available):"
          go list -m -u all ;;
  update) go get -u ./... && go mod tidy && echo "updated; review go.mod" ;;
  *) echo "usage: deps.sh {check|update}" >&2; exit 2 ;;
esac
