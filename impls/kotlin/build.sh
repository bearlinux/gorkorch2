#!/usr/bin/env bash
# Build gork-kotlin. `build.sh classes` (dev) or `build.sh native`.
# kotlinc + native-image; deps (SnakeYAML jar) managed by deps.sh.
set -euo pipefail
DIR=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)
GV=${GRAALVM_HOME:-$HOME/apps/graalvm-jdk-25.0.3+9.1}
KC=${KOTLIN_HOME:-$HOME/apps/kotlinc}
export JAVA_HOME=$GV
mode=${1:-classes}

JARS=$(bash "$DIR/deps.sh" classpath)
[[ -n "$JARS" && ! -e "${JARS%%:*}" ]] && { echo "deps missing; run: bash $DIR/deps.sh fetch" >&2; exit 1; }
STDLIB="$KC/lib/kotlin-stdlib.jar"

rm -rf "$DIR/classes"; mkdir -p "$DIR/classes"
# shellcheck disable=SC2046
"$KC/bin/kotlinc" ${JARS:+-cp "$JARS"} -d "$DIR/classes" $(find "$DIR/src" -name '*.kt')

# Materialize the shared example config as classpath resources (+ manifest) so
# the binary carries the examples for a standalone `gork setup`.
mkdir -p "$DIR/classes/config"
cp -rL "$DIR/config/." "$DIR/classes/config/"
( cd "$DIR/classes/config" && find . -type f -not -name '.manifest' | sed 's#^\./##' | sort ) > "$DIR/classes/config/.manifest"

if [[ "$mode" == native ]]; then
  CP="$DIR/classes:$STDLIB${JARS:+:$JARS}"
  NI_CFG=""
  # Reflection/resource hints for the json-schema-validator + jackson stack
  # (native-image can't see runtime reflection); see native-config/.
  [[ -d "$DIR/native-config" ]] && NI_CFG="-H:ConfigurationFileDirectories=$DIR/native-config"
  # shellcheck disable=SC2086
  # slf4j init happens at build time, so bake the verbosity property in to quiet
  # its one-time "No SLF4J providers were found" notice (we log nothing).
  "$GV/bin/native-image" --no-fallback -H:IncludeResources='config/.*' $NI_CFG \
    --initialize-at-build-time=org.slf4j -Dslf4j.internal.verbosity=ERROR \
    -cp "$CP" gork.MainKt -o "$DIR/gork"
fi
echo "build $mode ok"
