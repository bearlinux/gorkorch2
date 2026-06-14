#!/usr/bin/env bash
# Lightweight dependency management for gork-java — no Maven/Gradle. Deps are
# pinned below and fetched as jars into lib/. `check` compares each pin against
# Maven Central's latest release so you can confirm you're current at a glance.
set -euo pipefail
DIR=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)
LIB="$DIR/lib"
CENTRAL=https://repo1.maven.org/maven2

# groupPath = pinned version. Edit the version to upgrade; `check` flags drift.
# snakeyaml: config read/emit. networknt json-schema-validator (draft-07) +
# jackson (its parse backend) + slf4j-api: `config` schema validation. We pin
# networknt 1.5.x (classic Jackson 2.x namespace; native-image friendly) and
# deliberately OMIT its optional graalvm.js/joni/itu deps — they back JS-format
# and ECMA-regex features our schema never exercises, and would bloat the native
# image. slf4j-api ships with its built-in no-op provider, so no logging backend
# is needed.
DEPS_PATHS=(
  "org/yaml/snakeyaml"
  "com/networknt/json-schema-validator"
  "com/fasterxml/jackson/core/jackson-databind"
  "com/fasterxml/jackson/core/jackson-core"
  "com/fasterxml/jackson/core/jackson-annotations"
  "org/slf4j/slf4j-api"
)
declare -A PIN=(
  ["org/yaml/snakeyaml"]="2.6"
  ["com/networknt/json-schema-validator"]="1.5.9"
  ["com/fasterxml/jackson/core/jackson-databind"]="2.18.3"
  ["com/fasterxml/jackson/core/jackson-core"]="2.18.3"
  ["com/fasterxml/jackson/core/jackson-annotations"]="2.18.3"
  ["org/slf4j/slf4j-api"]="2.0.17"
)

latest() { curl -fsSL "$CENTRAL/$1/maven-metadata.xml" | sed -n 's:.*<release>\(.*\)</release>.*:\1:p' | head -1; }

cmd_check() {
  local rc=0 gp v l
  for gp in "${DEPS_PATHS[@]}"; do
    v=${PIN[$gp]}; l=$(latest "$gp")
    if [[ "$v" == "$l" ]]; then printf 'OK    %-24s %s (latest)\n' "${gp##*/}" "$v"
    else printf 'STALE %-24s pinned=%s latest=%s\n' "${gp##*/}" "$v" "$l"; rc=1; fi
  done
  return $rc
}

cmd_fetch() {
  mkdir -p "$LIB"; rm -f "$LIB"/*.jar
  local gp v art url want got
  for gp in "${DEPS_PATHS[@]}"; do
    v=${PIN[$gp]}; art=${gp##*/}; url="$CENTRAL/$gp/$v/$art-$v.jar"
    curl -fsSL -o "$LIB/$art-$v.jar" "$url"
    want=$(curl -fsSL "$url.sha1"); got=$(sha1sum "$LIB/$art-$v.jar" | awk '{print $1}')
    [[ "$want" == "$got" ]] || { echo "sha1 mismatch: $art-$v.jar (want $want got $got)" >&2; exit 1; }
    printf 'fetched %s (sha1 ok)\n' "$art-$v.jar"
  done
}

cmd_classpath() { ls "$LIB"/*.jar 2>/dev/null | paste -sd: || true; }

case "${1:-check}" in
  check) cmd_check ;;
  fetch) cmd_fetch ;;
  classpath) cmd_classpath ;;
  *) echo "usage: deps.sh {check|fetch|classpath}" >&2; exit 2 ;;
esac
