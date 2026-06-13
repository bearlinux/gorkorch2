#!/usr/bin/env bash
# Build gork-go. Materializes the shared example config into the package for
# //go:embed (embed can't follow the impls/go/config symlink), then builds —
# so the standalone binary carries the examples for `gork setup`.
set -euo pipefail
DIR=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)
rm -rf "$DIR/embedded"; mkdir -p "$DIR/embedded"
cp -rL "$DIR/config/." "$DIR/embedded/"
go -C "$DIR" build -o gork .
echo "build ok"
