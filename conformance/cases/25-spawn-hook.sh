# 25-spawn-hook (§2.1): per-runtime pre_spawn_hook / pre_runtime_hook,
# role-overridable. pre_spawn gates before worktree add; pre_runtime runs after
# worktree add but BEFORE prompt compose (so a hook-written layer file is
# included); a failing hook aborts (exit 4), and pre_runtime removes the worktree.
export GORK_AUTOACCEPT_TIMEOUT=1

# --- pre_spawn_hook string gate: nonzero aborts before any side effect ---
yq -i '.runtimes.claude-code.pre_spawn_hook = "exit 7"' "$GORK_CITY_FILE"
out=$(gork spawn polecat HK-1 2>&1); rc=$?
assert_exit 4 "$rc" "failing pre_spawn_hook -> exit 4"
assert_contains "hook aborted" "$out" "reports hook abort"
[[ -d "$GORK_CITY_DIR/worktrees/polecat_HK-1" ]] && d=yes || d=no
assert_eq "no" "$d" "aborted pre_spawn_hook created no worktree"

yq -i '.runtimes.claude-code.pre_spawn_hook = "true"' "$GORK_CITY_FILE"
out=$(gork spawn polecat HK-2 2>&1); rc=$?
assert_exit 0 "$rc" "passing pre_spawn_hook -> spawn proceeds"

# --- role runtime_overrides hook wins over the runtime hook ---
yq -i '.roles.reviewer.runtime = "claude-code"' "$GORK_CITY_FILE"
yq -i '.roles.reviewer.runtime_overrides.pre_spawn_hook = "exit 3"' "$GORK_CITY_FILE"
out=$(gork spawn reviewer RO-1 2>&1); rc=$?
assert_exit 4 "$rc" "role runtime_overrides hook overrides the runtime hook (would-pass base)"

# --- pre_runtime_hook {script,args} with ${var} interpolation runs BEFORE
#     compose, so a layer file it writes is included in the composed prompt ---
hook="$HARNESS_TMP/prep.sh"
cat > "$hook" <<'SH'
#!/usr/bin/env bash
printf 'HOOK-LAYER for %s\n' "$AGENT_ROLE" > "$1/HOOKGEN.md"
SH
chmod +x "$hook"
yq -i 'del(.runtimes.claude-code.pre_spawn_hook)' "$GORK_CITY_FILE"
yq -i ".runtimes.claude-code.pre_runtime_hook = {\"script\": \"$hook\", \"args\": [\"\${worktree}\"]}" "$GORK_CITY_FILE"
yq -i '.layers = ["role", "generated"]' "$GORK_CITY_FILE"
yq -i '.layer_files = [{"name":"generated","path":"HOOKGEN.md","relative_to":"worktree"}]' "$GORK_CITY_FILE"
gork spawn polecat PR-1 >/dev/null 2>&1; rc=$?
assert_exit 0 "$rc" "pre_runtime_hook spawn exits 0"
prompt=$(cat "$GORK_CITY_DIR/worktrees/polecat_PR-1/.gorkorch/.spawn/system-prompt.md" 2>/dev/null)
assert_contains "HOOK-LAYER for polecat" "$prompt" "pre_runtime_hook layer composed in (ran before compose; \${worktree} interpolated)"

# --- failing pre_runtime_hook aborts (exit 4) and removes the worktree ---
yq -i '.runtimes.claude-code.pre_runtime_hook = "exit 9"' "$GORK_CITY_FILE"
out=$(gork spawn polecat PR-2 2>&1); rc=$?
assert_exit 4 "$rc" "failing pre_runtime_hook -> exit 4"
[[ -d "$GORK_CITY_DIR/worktrees/polecat_PR-2" ]] && w=yes || w=no
assert_eq "no" "$w" "aborted pre_runtime_hook removed the worktree"
