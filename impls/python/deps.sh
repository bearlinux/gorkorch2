#!/usr/bin/env bash
# Dependency management for gork-python. `fetch` builds a venv with the pinned
# PyYAML; `check` compares against PyPI latest; `native` builds a PyInstaller
# onefile binary (self-contained, bundles python + PyYAML + config).
set -euo pipefail
DIR=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)
PYYAML=6.0.3
VENV="$DIR/.venv"

pypi_latest() { curl -fsSL "https://pypi.org/pypi/$1/json" | python3 -c 'import sys,json;print(json.load(sys.stdin)["info"]["version"])'; }

case "${1:-check}" in
  check)
    cur=$("$VENV/bin/python" -c 'import yaml;print(yaml.__version__)' 2>/dev/null || echo "(no venv)")
    latest=$(pypi_latest PyYAML)
    if [[ "$cur" == "$latest" ]]; then printf 'OK    PyYAML %s (latest)\n' "$cur"
    else printf 'INFO  PyYAML venv=%s pinned=%s latest=%s\n' "$cur" "$PYYAML" "$latest"; fi
    ;;
  fetch)
    python3 -m venv "$VENV"
    "$VENV/bin/pip" -q install --upgrade pip >/dev/null
    "$VENV/bin/pip" -q install "PyYAML==$PYYAML"
    printf 'venv ready: PyYAML==%s\n' "$PYYAML"
    ;;
  native)
    [[ -x "$VENV/bin/python" ]] || { echo "run deps.sh fetch first" >&2; exit 1; }
    "$VENV/bin/pip" -q install pyinstaller
    "$VENV/bin/pyinstaller" --onefile --name gork.bin \
      --add-data "$DIR/config:config" \
      --distpath "$DIR/dist" --workpath "$DIR/build" --specpath "$DIR/build" \
      "$DIR/gork.py" >/dev/null 2>&1
    printf 'frozen binary: %s\n' "$DIR/dist/gork.bin"
    ;;
  *) echo "usage: deps.sh {check|fetch|native}" >&2; exit 2 ;;
esac
