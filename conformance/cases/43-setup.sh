# 43-setup: provisions the city dir (idempotent), deploys roles, sets up mirror.
out=$(gork setup 2>&1); rc=$?
assert_exit 0 "$rc" "setup exits 0"
[[ -d "$GORK_CITY_DIR/worktrees" ]] && a=yes || a=no; assert_eq "yes" "$a" "worktrees dir created"
[[ -d "$GORK_CITY_DIR/mirrors" ]] && b=yes || b=no; assert_eq "yes" "$b" "mirrors dir created"
[[ -f "$GORK_CITY_DIR/roles/polecat/agents.md" ]] && c=yes || c=no; assert_eq "yes" "$c" "example role deployed"
[[ -f "$GORK_CITY_DIR/city.example.yaml" ]] && e=yes || e=no; assert_eq "yes" "$e" "example city config deployed"
[[ -d "$GORK_CITY_DIR/mirrors/testrepo" ]] && m=yes || m=no; assert_eq "yes" "$m" "repo mirror set up"

# idempotent re-run
out=$(gork setup 2>&1); rc=$?
assert_exit 0 "$rc" "setup is idempotent"
