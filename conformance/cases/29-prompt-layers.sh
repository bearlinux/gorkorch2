# 29-prompt-layers (§3.1): per-role layer selection — a role's .layers overrides
# the global list, including by listing and excluding by omitting.
yq -i '.roles.polecat.layers = ["role"]' "$GORK_CITY_FILE"

out=$(gork spawn polecat PL-1 --dry-run); rc=$?
assert_exit 0 "$rc" "dry-run exits 0"
assert_contains "    role|" "$out" "role layer included by per-role selection"
case "$out" in *"    user|"*) u=present;; *) u=absent;; esac
assert_eq "absent" "$u" "user layer excluded (not in role's layers)"
case "$out" in *"    repo|"*) r=present;; *) r=absent;; esac
assert_eq "absent" "$r" "repo layer excluded (not in role's layers)"
