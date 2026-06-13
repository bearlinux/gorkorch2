# 11-whoami: identity via env, and the not-managed exit-4 path.
out=$(AGENT_ROLE=polecat AGENT_SLUG=PRX-1 AGENT_SESSION=polecat_PRX-1 AGENT_CITY=testcity \
      gork whoami --output json); rc=$?
assert_exit 0 "$rc" "whoami via identity env exits 0"
assert_json '.role == "polecat"' "$out" "role from env"
assert_json '.slug == "PRX-1"' "$out" "slug from env"
assert_json '.session == "polecat_PRX-1"' "$out" "session from env"
assert_json '.city == "testcity"' "$out" "city from env"

# Redundant role_ prefix is normalized away by spawn, but whoami trusts env verbatim.
out=$(env -u AGENT_ROLE -u AGENT_SLUG -u TMUX -u TMUX_PANE gork whoami 2>&1); rc=$?
assert_exit 4 "$rc" "whoami outside a managed window exits 4"
assert_contains "not inside a managed agent window" "$out" "explains why"
