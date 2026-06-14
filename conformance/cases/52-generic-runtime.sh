# 52-generic-runtime (§349): a runtime defined entirely in config (no coded
# adapter) spawns and delivers the prompt to its configured prompt_file.
export GORK_AUTOACCEPT_TIMEOUT=1
yq -i '.runtimes.myrt.bin = "gork-stub-runtime"' "$GORK_CITY_FILE"
yq -i '.runtimes.myrt.prompt_file = ".gork/prompt.md"' "$GORK_CITY_FILE"

out=$(gork spawn polecat GEN-1 --runtime myrt 2>&1); rc=$?
assert_exit 0 "$rc" "config-defined runtime spawns"
wt="$GORK_CITY_DIR/worktrees/polecat_GEN-1"
[[ -f "$wt/.gork/prompt.md" ]] && p=yes || p=no
assert_eq "yes" "$p" "prompt written to config-defined prompt_file"
assert_contains "polecat" "$(cat "$wt/.gork/prompt.md" 2>/dev/null)" "composed prompt present"
names=$(tmux -L "$GORK_TMUX_SOCKET" list-windows -t "$GORK_CITY" -F '#{window_name}' 2>/dev/null)
assert_contains "polecat_GEN-1" "$names" "window created"

# A non-built-in runtime with no config is still unknown -> exit 2.
out=$(gork spawn polecat GEN-2 --runtime nope 2>&1); rc=$?
assert_exit 2 "$rc" "unknown (no-config) runtime -> exit 2"
assert_contains "unknown runtime" "$out" "reports unknown runtime"
