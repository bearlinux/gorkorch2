# 43-config-bootstrap (§2.9): `gork config city <name>` provisions a city-dir
# (idempotent), deploys examples + roles, writes city.yaml (.city), and
# registers the dir in <cities-file> setting the default when none is set.
# --no-register, --no-examples, --force (clobber guard), and --dry-run too.

cdir="$HARNESS_TMP/newcity"
out=$(gork config city downtown --city-dir "$cdir" 2>&1); rc=$?
assert_exit 0 "$rc" "config city exits 0"
[[ -d "$cdir/worktrees" ]] && a=yes || a=no; assert_eq "yes" "$a" "worktrees dir created"
[[ -d "$cdir/mirrors"  ]] && b=yes || b=no; assert_eq "yes" "$b" "mirrors dir created"
[[ -f "$cdir/roles/polecat/agents.md" ]] && c=yes || c=no; assert_eq "yes" "$c" "example role deployed"
[[ -f "$cdir/city.example.yaml" ]] && e=yes || e=no; assert_eq "yes" "$e" "example city config deployed"
[[ -f "$cdir/city.yaml" ]] && f=yes || f=no; assert_eq "yes" "$f" "live city.yaml written"
got=$(yq '.city' "$cdir/city.yaml"); assert_eq "downtown" "$got" ".city set to the named city"

# registered in <cities-file> with the default pointing at it
reg=$(yq '.cities[] | select(. == "'"$cdir"'")' "$GORK_CITIES_FILE"); assert_eq "$cdir" "$reg" "city-dir registered"
def=$(yq '.default' "$GORK_CITIES_FILE"); assert_eq "$cdir" "$def" "registry default set when unset"

# idempotent re-run
out=$(gork config city downtown --city-dir "$cdir" 2>&1); rc=$?
assert_exit 0 "$rc" "config city is idempotent"
n=$(yq '.cities | length' "$GORK_CITIES_FILE"); assert_eq "1" "$n" "re-register does not duplicate the path"

# clobber guard: renaming an already-set .city needs --force
out=$(gork config city uptown --city-dir "$cdir" 2>&1); rc=$?
assert_exit 3 "$rc" "overwriting an already-set .city refuses (3)"
got=$(yq '.city' "$cdir/city.yaml"); assert_eq "downtown" "$got" ".city unchanged after refused clobber"
out=$(gork config city uptown --city-dir "$cdir" --force 2>&1); rc=$?
assert_exit 0 "$rc" "--force allows the rename"
got=$(yq '.city' "$cdir/city.yaml"); assert_eq "uptown" "$got" ".city updated under --force"

# --no-register: write inside the city-dir, touch no shared file
cdir2="$HARNESS_TMP/unreg"
out=$(gork config city offgrid --city-dir "$cdir2" --no-register 2>&1); rc=$?
assert_exit 0 "$rc" "config city --no-register exits 0"
[[ -f "$cdir2/city.yaml" ]] && g=yes || g=no; assert_eq "yes" "$g" "--no-register still writes city.yaml"
present=$(yq '.cities[] | select(. == "'"$cdir2"'")' "$GORK_CITIES_FILE"); assert_eq "" "$present" "--no-register skips the registry"

# --no-examples: skip example deployment
cdir3="$HARNESS_TMP/bare"
gork config city minimal --city-dir "$cdir3" --no-examples >/dev/null 2>&1
[[ -f "$cdir3/city.example.yaml" ]] && h=yes || h=no; assert_eq "no" "$h" "--no-examples skips example deploy"
[[ -f "$cdir3/city.yaml" ]] && i=yes || i=no; assert_eq "yes" "$i" "--no-examples still writes city.yaml"

# --dry-run: print the merged result, write nothing
cdir4="$HARNESS_TMP/dry"
out=$(gork config city ghost --city-dir "$cdir4" --dry-run 2>&1); rc=$?
assert_exit 0 "$rc" "config city --dry-run exits 0"
assert_contains "city: ghost" "$out" "--dry-run prints the merged city.yaml"
[[ -e "$cdir4" ]] && j=yes || j=no; assert_eq "no" "$j" "--dry-run creates nothing"
