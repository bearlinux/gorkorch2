# 53-claude-extra-args (§353): config extra_args reach the claude-code argv
# (e.g. to disable unneeded MCP plugins).
export GORK_AUTOACCEPT_TIMEOUT=1
yq -i '.runtimes.claude-code.extra_args = ["--xtra-flag", "xval"]' "$GORK_CITY_FILE"

gork spawn polecat XA-1 >/dev/null 2>&1
sleep 0.4
dump=$(cat "$GORK_CITY_DIR/worktrees/polecat_XA-1/.stub-env" 2>/dev/null)
assert_contains "--xtra-flag" "$dump" "extra_args passed into the runtime argv"
assert_contains "xval" "$dump" "extra_args value passed too"
