# 45-config-schema (§2.9, §4): config validates the merged result against the
# embedded draft-07 schema before writing — schema-invalid -> exit 2, nothing
# written. Gated: when python jsonschema is unavailable, validation is skipped
# with a WARN and the write proceeds.

if python3 -c 'import jsonschema' >/dev/null 2>&1; then HAVE=1; else HAVE=0; fi

# Corrupt the live config with a schema-forbidden legacy key (top-level .models
# is rejected), then attempt a merge that must validate the whole document.
yq -i '.models = {"fast": "x"}' "$GORK_CITY_FILE"
before=$(cat "$GORK_CITY_FILE")
out=$(gork config runtime cursor --default-model m9 2>&1); rc=$?
if [[ $HAVE -eq 1 ]]; then
  assert_exit 2 "$rc" "merged schema-invalid config -> exit 2"
  after=$(cat "$GORK_CITY_FILE")
  [[ "$before" == "$after" ]] && nw=yes || nw=no; assert_eq "yes" "$nw" "invalid merge is not written"
  [[ -f "$GORK_CITY_FILE.bak" ]] && bk=yes || bk=no; assert_eq "no" "$bk" "no .bak on a rejected write"
else
  assert_exit 0 "$rc" "validation skipped without jsonschema (exit 0)"
  assert_contains "skipping schema validation" "$out" "warns that validation was skipped"
fi

# A clean document validates and is written.
yq -i 'del(.models)' "$GORK_CITY_FILE"
out=$(gork config runtime cursor --default-model good-1 2>&1); rc=$?
assert_exit 0 "$rc" "valid merge succeeds"
dm=$(yq '.runtimes.cursor.default_model' "$GORK_CITY_FILE"); assert_eq "good-1" "$dm" "valid merge is written"
