# 00-smoke: dispatcher basics. No tmux/git needed.
out=$(gork 2>&1); rc=$?
assert_exit 2 "$rc" "no-args exits 2"
assert_contains "usage:" "$out" "prints usage to stderr"

out=$(gork bogus 2>&1); rc=$?
assert_exit 2 "$rc" "unknown command exits 2"
assert_contains "unknown command" "$out" "reports unknown command"
