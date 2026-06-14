# conformance/lib/harness.sh — per-case throwaway world. Functions inherited into
# each case subshell; harness_up is called at the top of each case's subshell.

render_test_config(){
  cat <<YAML
city: ${GORK_CITY}
default_runtime: claude-code
fallback_runtime: claude-code
layers: [user, city, role, repo]
roles:
  polecat: { runtime: claude-code, first_turn: "Follow your role prompt." }
  mayor:   { keep_worktree: true }
runtimes:
  claude-code:
    bin: gork-stub-runtime
    idle_patterns: ["waiting for user input", "end of turn"]
    midturn_patterns: ["Working", "tokens)"]
  cursor:
    bin: gork-stub-runtime
    idle_patterns: ["waiting for user input"]
    midturn_patterns: ["Working", "tokens)"]
  opencode:
    bin: gork-stub-runtime
    idle_patterns: ["waiting for user input"]
    midturn_patterns: ["Working", "tokens)"]
repos:
  testrepo: { path: ${MAIN}, default_branch: master }
default_repo: testrepo
YAML
}

harness_up(){
  HARNESS_TMP=$(mktemp -d)
  trap 'harness_down' EXIT
  export TMUX_TMPDIR="$HARNESS_TMP"
  export GORK_TMUX_SOCKET="gork-test-$$-${RANDOM}"
  export GORK_CITY="testcity"
  MAIN="$HARNESS_TMP/main"; mkdir -p "$MAIN"
  git -C "$MAIN" init -q -b master
  git -C "$MAIN" config user.email t@t; git -C "$MAIN" config user.name t
  echo hello > "$MAIN/README.md"; git -C "$MAIN" add -A; git -C "$MAIN" commit -qm init
  export GORK_CITY_DIR="$HARNESS_TMP/city"; mkdir -p "$GORK_CITY_DIR/roles"
  # The role layer resolves under <roles-dir> = <city-dir>/roles (SPEC §3.2);
  # deploy the shipped role set there (what `gork config city` does in real use).
  cp -r "$ROOT/config/roles/." "$GORK_CITY_DIR/roles/" 2>/dev/null || true
  local bindir="$HARNESS_TMP/bin"; mkdir -p "$bindir"
  ln -sf "$IMPL_BIN" "$bindir/gork"
  ln -sf "$ROOT/conformance/stub-runtime/gork-stub-runtime" "$bindir/gork-stub-runtime"
  export PATH="$bindir:$PATH"
  # New topology (SPEC §3.1): config is <city-dir>/city.yaml, located via the
  # resolution chain. GORK_CITY_FILE pins it directly and doubles as the path
  # cases mutate with `yq -i`. Keep the registry inside the sandbox.
  export GORK_CITY_FILE="$GORK_CITY_DIR/city.yaml"; render_test_config > "$GORK_CITY_FILE"
  export GORK_CITIES_FILE="$HARNESS_TMP/cities.yaml"
  export GORK_CURSOR_ROOT="$HARNESS_TMP/cursor"   # keep cursor pre-trust out of real ~/.cursor
}

harness_down(){
  [[ -n "${GORK_TMUX_SOCKET:-}" ]] && tmux -L "$GORK_TMUX_SOCKET" kill-server 2>/dev/null
  [[ -n "${HARNESS_TMP:-}" && -d "${HARNESS_TMP:-}" ]] && rm -rf "$HARNESS_TMP"
  return 0
}
