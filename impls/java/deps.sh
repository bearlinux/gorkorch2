#!/usr/bin/env bash
# Lightweight dependency management for gork-java — no Maven/Gradle. Deps are
# pinned below and fetched as jars into lib/. `check` compares each pin against
# Maven Central's latest release so you can confirm you're current at a glance.
set -euo pipefail
DIR=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)
LIB="$DIR/lib"
CENTRAL=https://repo1.maven.org/maven2

# groupPath = pinned version. Edit the version to upgrade; `check` flags drift.
DEPS_PATHS=("org/yaml/snakeyaml")
declare -A PIN=( ["org/yaml/snakeyaml"]="2.6" )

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
