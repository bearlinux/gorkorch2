# 26-spawn-env (§344): config env map injected with precedence cli > role > city.
export GORK_AUTOACCEPT_TIMEOUT=1

yq -i '.env.FROM_CITY = "city"' "$GORK_CITY_FILE"
yq -i '.env.OVERRIDE = "city"' "$GORK_CITY_FILE"
yq -i '.roles.polecat.env.FROM_ROLE = "role"' "$GORK_CITY_FILE"
yq -i '.roles.polecat.env.OVERRIDE = "role"' "$GORK_CITY_FILE"

gork spawn polecat ENV-1 --env OVERRIDE=cli --env FROM_CLI=cli >/dev/null 2>&1
sleep 0.4
dump=$(cat "$GORK_CITY_DIR/worktrees/polecat_ENV-1/.stub-env" 2>/dev/null)

assert_contains "FROM_CITY=city" "$dump" "city-level env injected"
assert_contains "FROM_ROLE=role" "$dump" "role-level env injected"
assert_contains "FROM_CLI=cli" "$dump" "cli env injected"
assert_contains "OVERRIDE=cli" "$dump" "cli wins over role and city"
case "$dump" in *"OVERRIDE=role"*|*"OVERRIDE=city"*) lose=present;; *) lose=absent;; esac
assert_eq "absent" "$lose" "shadowed values not present (cli is the only OVERRIDE)"
