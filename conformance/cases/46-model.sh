# 46-model (§2.1): model resolution precedence — --model (bare id, or a
# <runtime>:<model> tuple that also reselects the runtime) > role
# runtime_overrides.default_model > runtime default_model. Unknown tuple runtime
# aborts (exit 2). Observed via spawn --dry-run.

# nothing configured -> (default)
out=$(gork spawn polecat M-1 --dry-run)
assert_contains "model:      (default)" "$out" "no model configured -> (default)"

# runtime default_model
yq -i '.runtimes.claude-code.default_model = "rt-default"' "$GORK_CITY_FILE"
out=$(gork spawn polecat M-2 --dry-run)
assert_contains "rt-default" "$out" "runtime default_model used"

# role runtime_overrides.default_model wins over the runtime default
yq -i '.roles.polecat.runtime_overrides.default_model = "role-default"' "$GORK_CITY_FILE"
out=$(gork spawn polecat M-3 --dry-run)
assert_contains "role-default" "$out" "role runtime_overrides.default_model wins over runtime default"

# --model (bare) wins over everything
out=$(gork spawn polecat M-4 --model cli-pick --dry-run)
assert_contains "cli-pick" "$out" "--model wins"

# --model <runtime>:<model> selects the runtime and passes the id
out=$(gork spawn polecat M-5 --model cursor:zoom --dry-run)
assert_contains "model:      zoom" "$out" "tuple model id passed through"
assert_contains "runtime:    cursor" "$out" "tuple reselects the runtime"

# unknown runtime in the tuple -> exit 2
out=$(gork spawn polecat M-6 --model bogusrt:x --dry-run 2>&1); rc=$?
assert_exit 2 "$rc" "unknown runtime in --model tuple -> exit 2"
