#!/usr/bin/env bash
# Build gork-java. `build.sh classes` (fast, for dev) or `build.sh native`.
set -euo pipefail
DIR=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)
GV=${GRAALVM_HOME:-$HOME/apps/graalvm-jdk-25.0.3+9.1}
mode=${1:-classes}
rm -rf "$DIR/classes"; mkdir -p "$DIR/classes"
# shellcheck disable=SC2046
"$GV/bin/javac" -d "$DIR/classes" $(find "$DIR/src" -name '*.java')
if [[ "$mode" == native ]]; then
  "$GV/bin/native-image" --no-fallback -cp "$DIR/classes" gork.Main -o "$DIR/gork"
fi
echo "build $mode ok"
