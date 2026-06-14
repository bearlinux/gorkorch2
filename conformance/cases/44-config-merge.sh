# 44-config-merge (§2.9): `config repo` / `config runtime` create-or-merge into
# the resolved city.yaml — never-delete, .bak before update, --path required for
# a new repo, --default / --bin / --extra-arg / --extra-env semantics, mirror
# setup, and the refuse-when-ambiguous target rule. The harness pins the city
# via GORK_CITY_FILE, so unqualified config ops target it.

# --- config repo: merge, derive branch, preserve unrelated keys, .bak, mirror ---
out=$(gork config repo webapp --path "$MAIN" 2>&1); rc=$?
assert_exit 0 "$rc" "config repo exits 0"
p=$(yq '.repos.webapp.path' "$GORK_CITY_FILE"); assert_eq "$MAIN" "$p" "repo path written"
db=$(yq '.repos.webapp.default_branch' "$GORK_CITY_FILE"); assert_eq "master" "$db" "default_branch derived from checkout HEAD"
keep=$(yq '.roles.polecat.runtime' "$GORK_CITY_FILE"); assert_eq "claude-code" "$keep" "merge preserves unrelated keys (never-delete)"
keep2=$(yq '.repos.testrepo.path' "$GORK_CITY_FILE"); assert_eq "$MAIN" "$keep2" "pre-existing repo preserved"
[[ -f "$GORK_CITY_FILE.bak" ]] && bk=yes || bk=no; assert_eq "yes" "$bk" ".bak written before update"
dr=$(yq '.default_repo' "$GORK_CITY_FILE"); assert_eq "testrepo" "$dr" ".default_repo unchanged without --default"
[[ -d "$GORK_CITY_DIR/mirrors/webapp" ]] && mm=yes || mm=no; assert_eq "yes" "$mm" "repo mirror created"

# --default sets .default_repo
gork config repo api --path "$MAIN" --no-mirror --default >/dev/null 2>&1
dr=$(yq '.default_repo' "$GORK_CITY_FILE"); assert_eq "api" "$dr" "--default sets .default_repo"

# --path required for a NEW repo; existing repo merges without it
out=$(gork config repo neverseen 2>&1); rc=$?
assert_exit 3 "$rc" "new repo without --path refuses (3)"
out=$(gork config repo testrepo --forge-url https://git.example.com 2>&1); rc=$?
assert_exit 0 "$rc" "existing repo merges without --path"
fu=$(yq '.repos.testrepo.forge_url' "$GORK_CITY_FILE"); assert_eq "https://git.example.com" "$fu" "forge_url merged onto existing repo"

# --no-mirror skips the mirror
gork config repo nomir --path "$MAIN" --no-mirror >/dev/null 2>&1
[[ -d "$GORK_CITY_DIR/mirrors/nomir" ]] && nm=yes || nm=no; assert_eq "no" "$nm" "--no-mirror skips the mirror"

# --- config runtime: default_model, extra_args (append, ordered), extra_env ---
gork config runtime cursor --default-model fast-1 --extra-arg --foo --extra-arg bar --extra-env K1=V1 >/dev/null 2>&1
dm=$(yq '.runtimes.cursor.default_model' "$GORK_CITY_FILE"); assert_eq "fast-1" "$dm" "runtime default_model set"
ea=$(yq '.runtimes.cursor.extra_args | join(",")' "$GORK_CITY_FILE"); assert_eq "--foo,bar" "$ea" "extra_args appended in order"
ev=$(yq '.runtimes.cursor.extra_env.K1' "$GORK_CITY_FILE"); assert_eq "V1" "$ev" "extra_env set"
cb=$(yq '.runtimes.cursor.bin' "$GORK_CITY_FILE"); assert_eq "gork-stub-runtime" "$cb" "runtime merge preserves bin (never-delete)"

# --bin defaults to the runtime name (written only when given)
gork config runtime customrt >/dev/null 2>&1
has=$(yq '.runtimes | has("customrt")' "$GORK_CITY_FILE"); assert_eq "true" "$has" "new runtime created"
b=$(yq '.runtimes.customrt.bin // "ABSENT"' "$GORK_CITY_FILE"); assert_eq "ABSENT" "$b" "--bin defaults to the name (not written)"
gork config runtime withbin --bin /opt/x/y >/dev/null 2>&1
b2=$(yq '.runtimes.withbin.bin' "$GORK_CITY_FILE"); assert_eq "/opt/x/y" "$b2" "--bin written when given"

# --- refuse-when-ambiguous: 2+ registered, none pinned (even with a default) ---
mkcity(){ mkdir -p "$1"; printf 'city: %s\n' "$2" > "$1/city.yaml"; }
c1="$HARNESS_TMP/amb1"; mkcity "$c1" amb1
c2="$HARNESS_TMP/amb2"; mkcity "$c2" amb2
nowhere="$HARNESS_TMP/elsewhere"; mkdir -p "$nowhere"
REG2="$HARNESS_TMP/reg2.yaml"; printf 'cities: [%s, %s]\ndefault: %s\n' "$c1" "$c2" "$c1" > "$REG2"
out=$( cd "$nowhere" && env -u GORK_CITY_FILE -u GORK_CITY_DIR GORK_CITIES_FILE="$REG2" \
       gork config repo x --path "$MAIN" --no-mirror 2>&1 ); rc=$?
assert_exit 3 "$rc" "config refuses ambiguous target even with a registry default"

# exactly one registered -> unambiguous, writes there
REG1="$HARNESS_TMP/reg1.yaml"; printf 'cities: [%s]\n' "$c1" > "$REG1"
( cd "$nowhere" && env -u GORK_CITY_FILE -u GORK_CITY_DIR GORK_CITIES_FILE="$REG1" \
  gork config repo solo --path "$MAIN" --no-mirror >/dev/null 2>&1 )
sp=$(yq '.repos.solo.path' "$c1/city.yaml"); assert_eq "$MAIN" "$sp" "single registered city is the unambiguous target"
