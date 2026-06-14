# 25-spawn-hook (§337): pre-spawn hook aborts spawn with exit 4, touches nothing.
export GORK_AUTOACCEPT_TIMEOUT=1

yq -i '.pre_spawn_hook = "exit 7"' "$GORK_CITY_FILE"
out=$(gork spawn polecat HK-1 2>&1); rc=$?
assert_exit 4 "$rc" "failing pre-spawn hook -> exit 4"
assert_contains "hook aborted" "$out" "reports hook abort"
[[ -d "$GORK_CITY_DIR/worktrees/polecat_HK-1" ]] && d=yes || d=no
assert_eq "no" "$d" "aborted hook created no worktree"

yq -i '.pre_spawn_hook = "true"' "$GORK_CITY_FILE"
out=$(gork spawn polecat HK-2 2>&1); rc=$?
assert_exit 0 "$rc" "passing pre-spawn hook -> spawn proceeds"
