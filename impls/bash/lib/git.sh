# lib/git.sh — city-dir mirror + detached agent worktrees. Source-once.
# Agent worktrees are added against the city-dir mirror, never the main checkout,
# so direct edits in main keep working exactly as before. (SPEC §4)
[[ -n "${_GORK_GIT:-}" ]] && return 0; _GORK_GIT=1

mirror_path(){ printf '%s/mirrors/%s' "${GORK_CITY_DIR}" "$1"; }   # repo name

# Clone the main checkout into the city-dir mirror (referencing main's objects).
ensure_mirror(){
  local repo=$1 main=$2 m; m=$(mirror_path "$repo")
  if [[ ! -e "$m" ]]; then
    mkdir -p "$(dirname "$m")"
    git clone -q --reference "$main" "$main" "$m" 2>/dev/null \
      || die "$EXIT_GENERIC" "mirror clone failed for $repo from $main"
  fi
  printf '%s' "$m"
}

# SHOULD FF-check the mirror before worktree create; non-fatal.
ff_check(){ git -C "$1" fetch -q origin 2>/dev/null || true; return 0; }

# Add a detached-HEAD worktree at the resolved SHA; verify HEAD, raise on drift.
worktree_add_detached(){
  local m=$1 wt=$2 ref=$3 sha
  sha=$(git -C "$m" rev-parse --verify "${ref}^{commit}" 2>/dev/null) \
    || sha=$(git -C "$m" rev-parse --verify "origin/${ref}^{commit}" 2>/dev/null) \
    || die "$EXIT_GENERIC" "cannot resolve ref: $ref"
  mkdir -p "$(dirname "$wt")"
  git -C "$m" worktree add -q --detach "$wt" "$sha" 2>/dev/null \
    || die "$EXIT_GENERIC" "git worktree add failed: $wt"
  local got; got=$(git -C "$wt" rev-parse HEAD)
  [[ "$got" == "$sha" ]] || die "$EXIT_DRIFT" "worktree HEAD drift: want $sha got $got"
}

worktree_remove(){
  local m=$1 force=$2 wt=$3
  git -C "$m" worktree remove ${force:+--force} "$wt" 2>/dev/null || true
  git -C "$m" worktree prune 2>/dev/null || true
}

# Dirty = uncommitted tracked changes or untracked files, excluding gork's own
# metadata (.gorkorch/, .stub-env). Used by kill to refuse without --force.
is_dirty(){
  local wt=$1 out
  out=$(git -C "$wt" status --porcelain 2>/dev/null | grep -vE '\.gorkorch(/|$)|\.stub-env$' || true)
  [[ -n "$out" ]]
}
