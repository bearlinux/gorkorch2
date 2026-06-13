#!/usr/bin/env bash
# Build gork-java. `build.sh classes` (fast, for dev) or `build.sh native`.
# Dependencies are jars fetched by deps.sh into lib/ (no Maven/Gradle).
set -euo pipefail
DIR=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)
GV=${GRAALVM_HOME:-$HOME/apps/graalvm-jdk-25.0.3+9.1}
mode=${1:-classes}

JARS=$(bash "$DIR/deps.sh" classpath)
[[ -n "$JARS" && ! -e "${JARS%%:*}" ]] && { echo "deps missing; run: bash $DIR/deps.sh fetch" >&2; exit 1; }

rm -rf "$DIR/classes"; mkdir -p "$DIR/classes"
# shellcheck disable=SC2046
"$GV/bin/javac" ${JARS:+-cp "$JARS"} -d "$DIR/classes" $(find "$DIR/src" -name '*.java')

# Materialize the shared example config as classpath resources (+ a manifest) so
# the binary carries the examples for a standalone `gork setup`.
mkdir -p "$DIR/classes/config"
cp -rL "$DIR/config/." "$DIR/classes/config/"
( cd "$DIR/classes/config" && find . -type f -not -name '.manifest' | sed 's#^\./##' | sort ) > "$DIR/classes/config/.manifest"

if [[ "$mode" == native ]]; then
  CP="$DIR/classes"; [[ -n "$JARS" ]] && CP="$JARS:$DIR/classes"
  NI_CFG=""
  [[ -d "$DIR/native-config" ]] && NI_CFG="-H:ConfigurationFileDirectories=$DIR/native-config"
  # shellcheck disable=SC2086
  "$GV/bin/native-image" --no-fallback -H:IncludeResources='config/.*' $NI_CFG -cp "$CP" gork.Main -o "$DIR/gork"
fi
echo "build $mode ok"
