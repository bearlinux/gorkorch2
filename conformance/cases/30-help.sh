# 30-help (§2 CLI contract): -h/--help is a real help facility, not an error.
# Top-level help documents the prompt layers (incl. repo = AGENTS.md read from
# the worktree) and the exit codes, prints to stdout, and exits 0. Every
# command has its own `-h` that exits 0 with a command-specific usage line and
# no side effects (the help short-circuits before the command runs).

# --- top-level help: stdout, exit 0, documents the prompt-layer model ---
out=$(gork --help); rc=$?
assert_exit 0 "$rc" "--help exits 0"
assert_contains "usage: gork" "$out" "--help prints a usage line"
assert_contains "prompt layers" "$out" "--help documents the prompt layers"
assert_contains "user -> city -> role -> repo" "$out" "--help states the default layer order"
assert_contains "AGENTS.md" "$out" "--help names the repo layer file (AGENTS.md)"
assert_contains "versions with the branch" "$out" "--help explains the repo layer versions with the branch"
assert_contains "exit codes:" "$out" "--help lists the exit-code contract"
assert_contains "GORK_CITY_FILE" "$out" "--help documents the config-resolution env vars"

# help must reach stdout (pipeable), not be buried on stderr
sout=$(gork --help 2>/dev/null)
assert_contains "prompt layers" "$sout" "--help writes to stdout"

# -h is an equivalent alias
h=$(gork -h); rc=$?
assert_exit 0 "$rc" "-h exits 0"
assert_contains "usage: gork" "$h" "-h prints a usage line"

# --- per-command help: every command answers -h with its own usage, exit 0 ---
for c in spawn send list kill close usage watch whoami config; do
  o=$(gork "$c" -h); rc=$?
  assert_exit 0 "$rc" "gork $c -h exits 0"
  assert_contains "usage: gork $c" "$o" "gork $c -h prints its own usage"
done

# --help is accepted as the alias too (spot-check)
o=$(gork spawn --help); rc=$?
assert_exit 0 "$rc" "gork spawn --help exits 0"
assert_contains "usage: gork spawn" "$o" "gork spawn --help prints spawn usage"

# a bad invocation is still an error (unchanged): usage to stderr, exit 2
out=$(gork bogus 2>&1); rc=$?
assert_exit 2 "$rc" "unknown command still exits 2 (help did not swallow errors)"
