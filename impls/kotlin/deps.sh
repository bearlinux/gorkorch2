#!/usr/bin/env bash
# Lightweight dependency management for gork-kotlin — no Gradle/Maven.
# Manages the SnakeYAML jar (in lib/) and the kotlinc distribution (in ~/apps),
# and `check` reports both against their latest upstream.
set -euo pipefail
DIR=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)
LIB="$DIR/lib"
CENTRAL=https://repo1.maven.org/maven2
KC=${KOTLIN_HOME:-$HOME/apps/kotlinc}
KOTLIN_VERSION=2.4.0

DEPS_PATHS=("org/yaml/snakeyaml")
declare -A PIN=( ["org/yaml/snakeyaml"]="2.6" )

mc_latest() { curl -fsSL "$CENTRAL/$1/maven-metadata.xml" | sed -n 's:.*<release>\(.*\)</release>.*:\1:p' | head -1; }

cmd_check() {
  local gp v l
  for gp in "${DEPS_PATHS[@]}"; do
    v=${PIN[$gp]}; l=$(mc_latest "$gp")
    if [[ "$v" == "$l" ]]; then printf 'OK    %-24s %s (latest)\n' "${gp##*/}" "$v"
    else printf 'STALE %-24s pinned=%s latest=%s\n' "${gp##*/}" "$v" "$l"; fi
  done
  local kl; kl=$(mc_latest org/jetbrains/kotlin/kotlin-stdlib)
  if [[ "$KOTLIN_VERSION" == "$kl" ]]; then printf 'OK    %-24s %s (latest)\n' kotlin "$KOTLIN_VERSION"
  else printf 'STALE %-24s pinned=%s latest=%s\n' kotlin "$KOTLIN_VERSION" "$kl"; fi
}

cmd_fetch() {
  mkdir -p "$LIB"; rm -f "$LIB"/*.jar
  local gp v art url want got
  for gp in "${DEPS_PATHS[@]}"; do
    v=${PIN[$gp]}; art=${gp##*/}; url="$CENTRAL/$gp/$v/$art-$v.jar"
    curl -fsSL -o "$LIB/$art-$v.jar" "$url"
    want=$(curl -fsSL "$url.sha1"); got=$(sha1sum "$LIB/$art-$v.jar" | awk '{print $1}')
    [[ "$want" == "$got" ]] || { echo "sha1 mismatch: $art-$v.jar" >&2; exit 1; }
    printf 'fetched %s (sha1 ok)\n' "$art-$v.jar"
  done
  if [[ ! -x "$KC/bin/kotlinc" ]]; then
    echo "fetching kotlin-compiler-$KOTLIN_VERSION..."
    curl -fsSL -o /tmp/kc.zip "https://github.com/JetBrains/kotlin/releases/download/v$KOTLIN_VERSION/kotlin-compiler-$KOTLIN_VERSION.zip"
    unzip -q /tmp/kc.zip -d "$(dirname "$KC")" && rm -f /tmp/kc.zip
  fi
  printf 'kotlinc: %s\n' "$("$KC/bin/kotlinc" -version 2>&1 | head -1)"
}

cmd_classpath() { ls "$LIB"/*.jar 2>/dev/null | paste -sd: || true; }

case "${1:-check}" in
  check) cmd_check ;;
  fetch) cmd_fetch ;;
  classpath) cmd_classpath ;;
  *) echo "usage: deps.sh {check|fetch|classpath}" >&2; exit 2 ;;
esac
