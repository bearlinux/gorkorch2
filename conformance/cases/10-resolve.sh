# 10-resolve (§3.1): active-config resolution chain, first hit wins —
# GORK_CITY_FILE > GORK_CITY_DIR > CWD discovery > <cities-file> default > XDG.
# Each rung points gork at a city.yaml carrying a distinctive .default_repo;
# `spawn --dry-run` echoes the resolved repo, so the repo name reveals which
# config file won. (Dry-run touches nothing and never consults GORK_CITY.)

mkcfg(){ # $1=file  $2=city  $3=repo-name
  mkdir -p "$(dirname "$1")"
  cat > "$1" <<YAML
city: $2
default_runtime: claude-code
roles: { r: { runtime: claude-code } }
runtimes: { claude-code: { bin: gork-stub-runtime } }
repos: { $3: { path: $MAIN, default_branch: master } }
default_repo: $3
YAML
}

A="$HARNESS_TMP/cityA";   mkcfg "$A/city.yaml"        cityA   RIGA
B="$HARNESS_TMP/cityB";   mkcfg "$B/city.yaml"        cityB   RIGB
C="$HARNESS_TMP/cityC";   mkcfg "$C/city.yaml"        cityC   RIGC
F="$HARNESS_TMP/explicit-city.yaml"; mkcfg "$F"       cityF   RIGF
XDGD="$HARNESS_TMP/xdg";  mkcfg "$XDGD/gork/city.yaml" cityXDG RIGXDG
NOWHERE="$HARNESS_TMP/nowhere"; mkdir -p "$NOWHERE"

# registry default -> cityC
REG="$HARNESS_TMP/registry.yaml"
printf 'cities: [%s, %s, %s]\ndefault: %s\n' "$A" "$B" "$C" "$C" > "$REG"

# 1. GORK_CITY_FILE beats GORK_CITY_DIR and the registry default.
out=$(GORK_CITY_FILE="$F" GORK_CITY_DIR="$A" GORK_CITIES_FILE="$REG" \
      gork spawn r R1 --dry-run 2>&1)
assert_contains "RIGF" "$out" "GORK_CITY_FILE wins"

# 2. GORK_CITY_DIR (no file) beats the registry default.
out=$(env -u GORK_CITY_FILE GORK_CITY_DIR="$A" GORK_CITIES_FILE="$REG" \
      gork spawn r R1 --dry-run 2>&1)
assert_contains "RIGA" "$out" "GORK_CITY_DIR beats registry"

# 3. CWD discovery (nearest city.yaml at/above $PWD) beats the registry default.
out=$( cd "$B" && env -u GORK_CITY_FILE -u GORK_CITY_DIR GORK_CITIES_FILE="$REG" \
       gork spawn r R1 --dry-run 2>&1 )
assert_contains "RIGB" "$out" "CWD discovery beats registry"

# 4. Registry default used when env + CWD pin nothing.
out=$( cd "$NOWHERE" && env -u GORK_CITY_FILE -u GORK_CITY_DIR GORK_CITIES_FILE="$REG" \
       gork spawn r R1 --dry-run 2>&1 )
assert_contains "RIGC" "$out" "registry default used as last named rung"

# 5. XDG fallback (<XDG_DATA_HOME>/gork) when nothing else resolves.
out=$( cd "$NOWHERE" && env -u GORK_CITY_FILE -u GORK_CITY_DIR \
       GORK_CITIES_FILE="$HARNESS_TMP/none.yaml" XDG_DATA_HOME="$XDGD" \
       gork spawn r R1 --dry-run 2>&1 )
assert_contains "RIGXDG" "$out" "XDG fallback when no env/cwd/registry"
