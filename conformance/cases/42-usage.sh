# 42-usage: parse a /usage block from the (stub) claude runtime into JSON.
# The test config points .runtimes.claude-code.bin at gork-stub-runtime; usage
# launches "<bin> usage" and the stub emits a usage block.
out=$(gork usage --timeout 3 2>&1); rc=$?
assert_exit 0 "$rc" "usage parses (exit 0)"
assert_json '.five_hour_remaining_pct == 42' "$out" "5-hour remaining %"
assert_json '.weekly_remaining_pct == 73' "$out" "weekly remaining %"
