#!/usr/bin/env bash
# Dependency management for gork-go. Modules are pinned in go.mod.
#   fetch  — download the pinned modules into the local module cache + tidy
#   check  — list available updates ([brackets] = newer exists)
#   update — bump to the latest and tidy
set -euo pipefail
DIR=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)
cd "$DIR"
case "${1:-fetch}" in
  fetch)  go mod download && go mod tidy && echo "deps fetched" ;;
  check)  echo "deps (a [v..] in brackets means a newer version is available):"
          go list -m -u all ;;
  update) go get -u ./... && go mod tidy && echo "updated; review go.mod" ;;
  *) echo "usage: deps.sh {fetch|check|update}" >&2; exit 2 ;;
esac
