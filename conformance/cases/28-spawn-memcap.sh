# 28-spawn-memcap (§381): mem_cap surfaces in the dry-run plan (real launch wraps
# in systemd-run when available; dry-run is the deterministic assertion).
yq -i '.mem_cap = "2G"' "$GORK_CITY_FILE"
out=$(gork spawn polecat MC-1 --dry-run); rc=$?
assert_exit 0 "$rc" "dry-run exits 0"
assert_contains "mem cap:" "$out" "plan lists a memory cap"
assert_contains "2G" "$out" "plan shows the configured cap"
