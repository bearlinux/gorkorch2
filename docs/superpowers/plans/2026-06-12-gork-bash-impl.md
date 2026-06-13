# gork-bash Full Implementation + Conformance Harness — Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Build `gork-bash`, a full bash implementation of every command in `SPEC.md`, plus the language-neutral conformance harness (stub runtime + black-box assertions) that proves it conformant and will later gate the Go/Java impls.

**Architecture:** A thin dispatcher (`bin/gork`) sources focused libraries (`lib/*.sh`) and per-command files (`commands/*.sh`). All deployment identity lives in YAML config parsed via `yq`; JSON output is emitted by hand (tiny) and validated with `jq`. The orchestrator drives `git` (city-dir mirror + detached worktrees) and `tmux` (windows, paste-inject, capture-pane). A separate `conformance/` tree runs the binary as a black box against a private tmux server and a throwaway git repo, using a **stub runtime** (a fake pane occupant) so the full spawn→close lifecycle is deterministic — real `claude-code`/`cursor`/`opencode` spawns are a manual smoke layer on top.

**Tech Stack:** Bash 4+ (macOS 3.2 gap is a documented finding — the binary hard-requires ≥4 with an actionable error), `git`, `tmux`, `yq` (YAML), `jq` (JSON assertions in tests). No language-registry dependencies.

---

## Conventions (read once, applied everywhere)

**Exit-code matrix** (from `SPEC.md` §2 + §4). `1` is reserved (never assigned). Shared: `3` = precondition refused (overridable), `4` = target not found.

| Command | 0 | 2 | 3 | 4 | 5 |
|---|---|---|---|---|---|
| `spawn` | ok | generic / name collision / model-unknown | protected main checkout has divergent local work | pre-spawn hook aborted | worktree-checkout drift |
| `send` | delivered | generic | refused mid-turn (`--force-mid-turn` overrides) | session not found / ambiguous | — |
| `list` | ok (incl. empty) | generic | — | — | — |
| `kill` | ok | generic | refused: dirty worktree without `--force` | session not found | — |
| `close` | ok | generic | refused: ambiguous target (incl. `$TMUX_PANE` self-resolve failure) | session not found | — |
| `usage` | parsed | format changed | couldn't reach Claude | — | — |
| `watch` | watched window disappeared/reaped | generic | — | window not found at first poll | — |
| `whoami` | ok | generic | — | not inside a managed agent window | — |

**Output discipline:** stdout = machine contract (JSON where specified) only; all human prose → stderr. Never `echo` diagnostics to stdout.

**TDD loop for every task:** write the failing conformance/unit assertion → run it, watch it fail → implement minimally → run it, watch it pass → commit. Commit messages end with the `Co-Authored-By: Claude Opus 4.8 (1M context) <noreply@anthropic.com>` trailer.

**File-size discipline:** keep each `lib/*.sh` and `commands/*.sh` under ~150 lines and single-responsibility; split when a file grows past that.

---

## File Structure (decomposition locked here)

```
impls/bash/
  bin/gork                     # dispatcher: parse subcommand, source libs, route, exit
  lib/
    core.sh                    # bash-version guard, EXIT_* constants, die()/warn()/log(), require_cmd()
    config.sh                  # yq-backed YAML load + precedence resolution (cli > rig > city)
    naming.sh                  # normalize_slug(), session_name(), parse_session()
    git.sh                     # ensure_mirror(), ff_check(), worktree_add_detached(), worktree_remove()
    tmux.sh                    # ensure_session(), new_window(), send_text(), capture(), list_windows()
    prompt.sh                  # compose_prompt() — cat-concat of resolved layers
    classify.sh                # pane_state() — runtime-aware idle/mid-turn classifier
    runtime/
      claude_code.sh           # argv build, prompt path (.gorkorch/.spawn/system-prompt.md), in-pane auto-accept
      cursor.sh                # bare cursor-agent TUI, .workspace-trusted, input-ready poll
      opencode.sh              # .opencode/agents/<role>.md + opencode.json, --agent
  commands/
    spawn.sh list.sh send.sh kill.sh close.sh usage.sh watch.sh whoami.sh setup.sh
  config/
    city.example.yaml          # example city config (schema reference)
    rig.example.yaml           # example rig config
    roles/<role>/agents.md     # example role prompts (polecat, reviewer, ...)
conformance/
  run.sh                       # discover + run cases against `gork` on a run-local PATH
  lib/
    assert.sh                  # assert_eq, assert_exit, assert_json, assert_contains, ...
    harness.sh                 # private tmux server, throwaway repo, PATH symlink, teardown traps
  stub-runtime/gork-stub-runtime  # fake runtime: occupies pane, modes idle|running|input-wait
  cases/                       # NN-<name>.sh black-box cases, one concern each
```

`<cli>` is `gork`. The build installs the artifact as `gork-bash`; `conformance/run.sh` symlinks the impl-under-test to `gork` on a run-local `PATH` so cases and composed prompts are impl-agnostic.

---

## Phase 0 — Scaffolding, harness, stub runtime (the test substrate)

Goal: a runnable (empty) `gork`, a private-tmux/throwaway-git harness, the stub runtime, and assertion helpers. Milestone: `conformance/run.sh` executes and reports 0 failures over a trivial smoke case.

### Task 0.1: Repo skeleton + dispatcher + core.sh

**Files:**
- Create: `impls/bash/bin/gork`
- Create: `impls/bash/lib/core.sh`

- [ ] **Step 1 — `lib/core.sh` (complete):**

```bash
# lib/core.sh — shared primitives. Source-once.
[[ -n "${_GORK_CORE:-}" ]] && return 0; _GORK_CORE=1
set -o pipefail

# Bash version guard (macOS ships 3.2; we require associative arrays).
if (( BASH_VERSINFO[0] < 4 )); then
  printf 'gork: requires bash >= 4 (found %s). On macOS: brew install bash.\n' \
    "${BASH_VERSION}" >&2
  exit 2
fi

# Exit codes (SPEC §2/§4). 1 is reserved and never assigned.
readonly EXIT_OK=0 EXIT_GENERIC=2 EXIT_REFUSED=3 EXIT_NOTFOUND=4 EXIT_DRIFT=5

warn() { printf 'gork: %s\n' "$*" >&2; }                 # human prose -> stderr
log()  { [[ -n "${GORK_DEBUG:-}" ]] && printf 'gork: %s\n' "$*" >&2; return 0; }
die()  { local code=$1; shift; warn "$*"; exit "$code"; }

require_cmd() { command -v "$1" >/dev/null 2>&1 || die "$EXIT_GENERIC" "missing required tool: $1"; }
```

- [ ] **Step 2 — `bin/gork` dispatcher (complete):**

```bash
#!/usr/bin/env bash
set -euo pipefail
_here=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd)
source "$_here/lib/core.sh"
cmd=${1:-}; shift || true
case "$cmd" in
  spawn|send|list|kill|close|usage|watch|whoami|setup)
    source "$_here/commands/$cmd.sh"; "cmd_$cmd" "$@" ;;
  -h|--help|"") printf 'usage: gork {spawn,send,list,kill,close,usage,watch,whoami,setup} ...\n' >&2; exit "${EXIT_GENERIC:-2}" ;;
  *) printf 'gork: unknown command: %s\n' "$cmd" >&2; exit "${EXIT_GENERIC:-2}" ;;
esac
```

- [ ] **Step 3 — make executable, commit:** `chmod +x impls/bash/bin/gork` ; commit `feat(bash): dispatcher + core primitives`.

### Task 0.2: Conformance assertion + harness libs

**Files:**
- Create: `conformance/lib/assert.sh`, `conformance/lib/harness.sh`

- [ ] **Step 1 — `assert.sh` (complete):**

```bash
# conformance/lib/assert.sh
_FAIL=0; _N=0
_ok(){ _N=$((_N+1)); printf '  ok %d - %s\n' "$_N" "$1"; }
_no(){ _N=$((_N+1)); _FAIL=$((_FAIL+1)); printf '  not ok %d - %s\n' "$_N" "$1"; [[ -n "${2:-}" ]] && printf '    # %s\n' "$2"; }
assert_exit(){ local want=$1 got=$2 msg=$3; [[ "$got" == "$want" ]] && _ok "$msg" || _no "$msg" "exit want=$want got=$got"; }
assert_eq(){ [[ "$2" == "$1" ]] && _ok "$3" || _no "$3" "want=[$1] got=[$2]"; }
assert_contains(){ case "$2" in *"$1"*) _ok "$3";; *) _no "$3" "missing [$1] in output";; esac; }
assert_json(){ printf '%s' "$2" | jq -e "$1" >/dev/null 2>&1 && _ok "$3" || _no "$3" "jq filter failed: $1"; }
finish(){ printf '# %d assertions, %d failures\n' "$_N" "$_FAIL"; [[ "$_FAIL" -eq 0 ]]; }
```

- [ ] **Step 2 — `harness.sh` (complete):** a private tmux server on a per-run socket, a throwaway "main checkout" git repo, a city-dir, and the `gork` PATH symlink — all torn down on EXIT.

```bash
# conformance/lib/harness.sh
harness_up(){
  HARNESS_TMP=$(mktemp -d)
  export TMUX_TMPDIR="$HARNESS_TMP"
  export GORK_TMUX_SOCKET="gork-test-$$"          # tmux.sh uses tmux -L "$GORK_TMUX_SOCKET"
  export GORK_CITY="testcity"
  # main checkout (the protected repo)
  MAIN="$HARNESS_TMP/main"; mkdir -p "$MAIN"
  git -C "$MAIN" init -q; git -C "$MAIN" config user.email t@t; git -C "$MAIN" config user.name t
  echo hello > "$MAIN/README.md"; git -C "$MAIN" add -A; git -C "$MAIN" commit -qm init
  export GORK_CITY_DIR="$HARNESS_TMP/city"; mkdir -p "$GORK_CITY_DIR"
  # run-local PATH: symlink impl-under-test to `gork`, prepend stub-runtime + bin shims
  BINDIR="$HARNESS_TMP/bin"; mkdir -p "$BINDIR"
  ln -sf "$IMPL_BIN" "$BINDIR/gork"
  ln -sf "$ROOT/conformance/stub-runtime/gork-stub-runtime" "$BINDIR/gork-stub-runtime"
  export PATH="$BINDIR:$PATH"
  export GORK_CONFIG="$HARNESS_TMP/city.yaml"; render_test_config > "$GORK_CONFIG"
}
harness_down(){ tmux -L "$GORK_TMUX_SOCKET" kill-server 2>/dev/null || true; rm -rf "$HARNESS_TMP"; }
trap harness_down EXIT
```

(`render_test_config` and `IMPL_BIN`/`ROOT` are provided by `run.sh`; see 0.4.)

- [ ] **Step 3 — Commit** `test(conformance): assertion + harness libs`.

### Task 0.3: Stub runtime

**Files:** Create `conformance/stub-runtime/gork-stub-runtime`

- [ ] **Step 1 — stub (complete):** occupies the pane and renders text the classifier keys on. Modes via `$1`: `idle` (prints an end-of-turn footer then sleeps), `running` (prints a spinner+activity line), `input-wait` (prints the input-ready prompt). Default `idle`.

```bash
#!/usr/bin/env bash
mode=${1:-idle}
case "$mode" in
  running)    printf '\n⠋ Working… (12.3k tokens)\n' ;;
  input-wait) printf '\n› waiting for user input\n' ;;
  *)          printf '\n● Done. (end of turn)\n› \n' ;;
esac
# Stay alive so the window/pane persists for list/close/classify.
while :; do sleep 3600; done
```

- [ ] **Step 2 — executable + commit:** `chmod +x`; commit `test(conformance): stub runtime`.

### Task 0.4: `run.sh` + first smoke case

**Files:** Create `conformance/run.sh`, `conformance/cases/00-smoke.sh`

- [ ] **Step 1 — `run.sh` (complete):** resolves `ROOT`, picks `IMPL_BIN` (default `$ROOT/impls/bash/bin/gork`, overridable via `$1` so Go/Java reuse it), defines `render_test_config` (writes a minimal valid city YAML referencing `$MAIN` as the repo and the stub as the runtime), sources libs, runs each `cases/*.sh` in a subshell, aggregates pass/fail, exits non-zero on any failure.

- [ ] **Step 2 — `00-smoke.sh`:** asserts `gork` with no args exits 2 and prints usage to stderr.

```bash
out=$(gork 2>&1); rc=$?
assert_exit 2 "$rc" "no-args exits 2"
assert_contains "usage:" "$out" "prints usage"
```

- [ ] **Step 3 — run:** `bash conformance/run.sh` → expect all ok, exit 0. Commit `test(conformance): runner + smoke`.

---

## Phase 1 — Config + read commands (`whoami`, `list`)

Goal: config loading and the two read-only commands. Establishes JSON-out, identity resolution, and tmux reads. Milestone: `whoami`/`list` conformance green.

### Task 1.1: `config.sh` + example configs + schema

**Files:** Create `impls/bash/lib/config.sh`, `impls/bash/config/city.example.yaml`, `impls/bash/config/rig.example.yaml`

**Config schema (the contract; cardinality city=1, rig=N per city):**

```yaml
# city.example.yaml
city: <city>                      # names the shared tmux session
city_dir: ~/.local/share/gork     # mirrors/ + worktrees/ live here
default_runtime: claude-code
fallback_runtime: claude-code
layers: [user, city, role, repo]  # prompt composition order
models: { fast: <model>, deep: <model> }
roles:
  polecat:  { ephemeral: true,  runtime: claude-code, first_turn: "Follow your role prompt." }
  mayor:    { ephemeral: false, persistent: true }
runtimes:
  claude-code:
    idle_patterns:    ["waiting for user input", "end of turn"]
    midturn_patterns: ["Working…", "tokens)"]
repos:
  <target-repo>: { path: /abs/path, default_branch: master }
```

- [ ] **Step 1 — failing test** `cases/10-config.sh`: with the harness config, `gork whoami` (after 1.2) and a `--dry-run` later read `city`/`city_dir`. For now unit-test the loader via a tiny harness: `config_get city` returns `testcity`.
- [ ] **Step 2 — `config.sh` (key functions):**

```bash
# Resolve config file: $GORK_CONFIG or XDG. Get a scalar by yq path.
config_file(){ printf '%s' "${GORK_CONFIG:-$HOME/.config/gork/city.yaml}"; }
config_get(){ yq -r "$1 // \"\"" "$(config_file)"; }   # $1 = yq path expr, e.g. '.city'
# Precedence resolve: cli arg wins, else rig override, else city, else default.
resolve(){ local cli=$1 path=$2 def=${3:-}; [[ -n "$cli" ]] && { printf '%s' "$cli"; return; }; local v; v=$(config_get "$path"); printf '%s' "${v:-$def}"; }
```

- [ ] **Step 3 — run/pass; commit** `feat(bash): yq-backed config loader + example schema`.

### Task 1.2: `naming.sh` + `whoami`

**Files:** Create `impls/bash/lib/naming.sh`, `impls/bash/commands/whoami.sh`; case `cases/11-whoami.sh`

- [ ] **Step 1 — `naming.sh` (complete):**

```bash
# role names MUST NOT contain '_'; slug unrestricted; parse on FIRST '_'.
normalize_slug(){ local role=$1 slug=$2; printf '%s' "${slug#${role}_}"; }   # strip redundant leading role_
session_name(){ printf '%s_%s' "$1" "$2"; }                                  # role, slug
parse_session(){ local s=$1; printf '%s %s' "${s%%_*}" "${s#*_}"; }          # -> "role slug"
```

- [ ] **Step 2 — failing `cases/11-whoami.sh`:** outside a managed window → exit 4; inside (simulate by exporting identity env + `$TMUX_PANE` in a real stub window) → JSON with role/slug/session/city.
- [ ] **Step 3 — `whoami.sh`:** resolve via identity env first; fallback to `$TMUX_PANE` → window name → `parse_session`. `--output json|table`. Not in a managed window → `die $EXIT_NOTFOUND`.
- [ ] **Step 4 — run/pass; commit** `feat(bash): whoami + naming helpers`.

### Task 1.3: `tmux.sh` + `list`

**Files:** Create `impls/bash/lib/tmux.sh`, `impls/bash/commands/list.sh`; case `cases/12-list.sh`

- [ ] **Step 1 — `tmux.sh` (key functions):**

```bash
_t(){ tmux -L "${GORK_TMUX_SOCKET:-default}" "$@"; }
ensure_session(){ _t has-session -t "$GORK_CITY" 2>/dev/null || _t new-session -d -s "$GORK_CITY" -n _placeholder; }
list_windows(){ _t list-windows -t "$GORK_CITY" -F '#{window_index}|#{window_name}|#{pane_pid}' 2>/dev/null; }
```

- [ ] **Step 2 — failing `cases/12-list.sh`:** empty session (or none) → `{"session":...,"windows":[]}` and exit 0; after spawning a stub window → window present with `index`,`name`,`pid`.
- [ ] **Step 3 — `list.sh`:** build the `{session, windows[]}` envelope by hand (loop `list_windows`, emit JSON via printf with proper escaping), filter the `_placeholder`. `--output table` for humans. Empty → still exit 0.
- [ ] **Step 4 — assert with `jq`:** `assert_json '.windows｜length==0' ...`; commit `feat(bash): list + tmux read helpers`.

---

## Phase 2 — `spawn` (the core, claude-code adapter)

Goal: the full spawn lifecycle against `claude-code`, plus `--dry-run` and `--reuse-worktree`. Milestone: spawn-with-stub-runtime lifecycle green; `--dry-run` plan asserted.

### Task 2.1: `git.sh` (mirror + detached worktree + drift)

**Files:** Create `impls/bash/lib/git.sh`; case `cases/20-git.sh`

- [ ] **Step 1 — failing test:** `worktree_add_detached` creates `<city-dir>/worktrees/<session>` at the resolved SHA; HEAD matches; mirror exists referencing main.
- [ ] **Step 2 — key functions:**

```bash
ensure_mirror(){ local repo=$1 main=$2 m="$GORK_CITY_DIR/mirrors/$repo"
  [[ -d "$m" ]] || git clone -q --reference "$main" "$main" "$m"; printf '%s' "$m"; }
ff_check(){ git -C "$1" fetch -q origin && git -C "$1" merge-base --is-ancestor HEAD origin/HEAD 2>/dev/null || true; }
worktree_add_detached(){ local m=$1 wt=$2 ref=$3 sha; sha=$(git -C "$m" rev-parse "$ref") \
  || die "$EXIT_GENERIC" "bad ref: $ref"; git -C "$m" worktree add -q --detach "$wt" "$sha"
  [[ "$(git -C "$wt" rev-parse HEAD)" == "$sha" ]] || die "$EXIT_DRIFT" "worktree HEAD drift"; }
worktree_remove(){ git -C "$1" worktree remove ${2:+--force} "$3" 2>/dev/null; }
```

- [ ] **Step 3 — run/pass; commit** `feat(bash): git mirror + detached worktree helpers`.

### Task 2.2: `prompt.sh` (layer composition)

**Files:** Create `impls/bash/lib/prompt.sh`; case `cases/21-prompt.sh`

- [ ] **Step 1 — failing test:** given user/city/role layer files present and repo layer absent, `compose_prompt` concatenates present layers blank-line-joined in configured order, skips the absent one, and reports per-layer resolution for `--dry-run`.
- [ ] **Step 2 — implementation:** resolve each layer to a path (role layer = `roles/<role>/agents.md`; repo layer = worktree `AGENTS.md`), `cat`-concat present ones with a blank line separator, write to the runtime's prompt path. Pure concatenation — no templating.
- [ ] **Step 3 — run/pass; commit** `feat(bash): prompt layer composition`.

### Task 2.3: claude-code adapter

**Files:** Create `impls/bash/lib/runtime/claude_code.sh`; case `cases/22-claude-argv.sh`

- [ ] **Step 1 — failing test:** adapter builds argv `claude --dangerously-skip-permissions --disallowedTools AskUserQuestion --settings <fleet> --name <session> --append-system-prompt-file <path> <first_turn>` (+`--model` when set); writes prompt to `<worktree>/.gorkorch/.spawn/system-prompt.md`; injects `CLAUDE_CODE_ENABLE_PROMPT_SUGGESTION=false`. (Assert via `--dry-run` plan text — no real claude.)
- [ ] **Step 2 — implementation:** functions `cc_prompt_path`, `cc_build_argv`, `cc_post_spawn_autoaccept` (poll pane ≤15s for the bypass-permissions dialog, accept, WARN-and-continue on timeout). No `~/.claude.json` mutation (SPEC drift note).
- [ ] **Step 3 — run/pass; commit** `feat(bash): claude-code runtime adapter`.

### Task 2.4: `spawn.sh` wiring + `--dry-run` + `--reuse-worktree`

**Files:** Create `impls/bash/commands/spawn.sh`; cases `cases/23-spawn-dryrun.sh`, `cases/24-spawn-lifecycle.sh`

- [ ] **Step 1 — failing `23-spawn-dryrun.sh`:** `spawn polecat PRX-1 --dry-run` prints a plan listing worktree add, tmux window, env, runtime, model, first turn, and each prompt layer path + resolved?; touches nothing (no worktree, no window); exit 0.
- [ ] **Step 2 — failing `24-spawn-lifecycle.sh`:** real `spawn` with `default_runtime` pointed at `gork-stub-runtime` creates `<city-dir>/worktrees/polecat_PRX-1`, a tmux window `polecat_PRX-1` with identity env (`AGENT_ROLE=polecat` etc.), composed prompt file present. Collision (existing worktree, no `--reuse-worktree`) → exit 2. `--reuse-worktree` skips add; pre-existing window → exit 2.
- [ ] **Step 3 — implement `cmd_spawn`:** arg parse (`--repo --branch --first-action --roles-dir --env --switch --dry-run --runtime --model --input-wait-timeout --reuse-worktree`); normalize slug; resolve repo/branch/model/runtime/first-turn (cli>config); collision checks (exit 2); ensure mirror + FF-check; worktree add (or reuse); compose prompt; `ensure_session`; `new_window -d` at worktree cwd with `-e KEY=VALUE` identity env; enforce `TMUX_COMMAND_MAX_BYTES=8192`; launch runtime adapter; paste-inject first turn (literal text, settle, separate Enter); best-effort worktree cleanup on post-add abort. Exit codes per matrix.
- [ ] **Step 4 — run both cases/pass; commit** `feat(bash): spawn lifecycle (claude-code) + dry-run + reuse`.

---

## Phase 3 — `send`, `close` (classifier + self-close)

Goal: paste-inject delivery with mid-turn refusal, and worktree-safe close. Milestone: send/close conformance green.

### Task 3.1: `classify.sh`

**Files:** Create `impls/bash/lib/classify.sh`; case `cases/30-classify.sh`

- [ ] **Step 1 — failing test:** against stub panes in each mode, `pane_state <session>` returns `running` (spinner+tokens), `idle` (end-of-turn footer), or `input-wait` using the runtime's configured patterns; end-of-turn footer classifies idle even if a verb appears earlier.
- [ ] **Step 2 — implementation:** `capture` last N lines; test midturn_patterns then idle_patterns from config; treat footers as idle.
- [ ] **Step 3 — run/pass; commit** `feat(bash): runtime-aware pane classifier`.

### Task 3.2: `send.sh`

**Files:** Create `impls/bash/commands/send.sh`; case `cases/31-send.sh`

- [ ] **Step 1 — failing test:** `send <session> <text>` to an idle stub delivers (exit 0); to a `running` stub refuses (exit 3) with a busy snippet on stderr; `--force-mid-turn` delivers anyway (exit 0); unknown/ambiguous session → exit 4.
- [ ] **Step 2 — implementation:** resolve session→window (ambiguity→exit 4); `pane_state`; refuse mid-turn unless `--force-mid-turn`; deliver as `send-keys -l` literal then a SEPARATE Enter.
- [ ] **Step 3 — run/pass; commit** `feat(bash): send with mid-turn refusal`.

### Task 3.3: `close.sh`

**Files:** Create `impls/bash/commands/close.sh`; case `cases/32-close.sh`

- [ ] **Step 1 — failing test:** `close <session>` (other window) removes worktree then kills window (ephemeral role); persistent role keeps worktree; no-arg self-close resolves via `$TMUX_PANE` (simulate in a stub window running `gork close`), chdirs out before `git worktree remove`, removes-before-kill; ambiguous `$TMUX_PANE` → exit 3; unknown → exit 4.
- [ ] **Step 2 — implementation:** resolve target (arg or `$TMUX_PANE`-self, None on ambiguity → exit 3); look up role ephemeral/persistent from config; `cd` to `$GORK_CITY_DIR` (or `/`); `worktree_remove` unless persistent; `kill-window`. Remove-before-kill ordering.
- [ ] **Step 3 — run/pass; commit** `feat(bash): close with self-resolve + chdir-before-remove`.

---

## Phase 4 — `kill`, `watch`, `usage`, `setup`

Goal: remaining commands. Milestone: all-command conformance green.

### Task 4.1: `kill.sh`
- [ ] Case `cases/40-kill.sh`: tears down window + removes worktree; `--force` for dirty (else exit 3); `--all-stopped` reaps windows whose runtime pid exited; unknown → exit 4. Implement, run/pass, commit `feat(bash): kill (+force, +all-stopped)`.

### Task 4.2: `watch.sh`
- [ ] Case `cases/41-watch.sh`: block-polls `list` for one window; idle after `--idle-threshold` consecutive idle polls (reuses `classify`); `--reap` closes at threshold (honoring persistent rules) and exits 0; window vanished → exit 0; missing at first poll → exit 4. Implement, run/pass, commit `feat(bash): watch (+reap)`.

### Task 4.3: `usage.sh`
- [ ] Case `cases/42-usage.sh`: against a stub that prints a fake `/usage` block, emits single-line JSON of 5h-window + weekly remaining %; format-unparseable → exit 2 (use a stub mode emitting garbage). Real-Claude reachability is the manual smoke. Implement, run/pass, commit `feat(bash): usage probe`.

### Task 4.4: `setup.sh`
- [ ] Case `cases/43-setup.sh`: PATH check; deploys example configs into `<city-dir>` (creating it); optional XDG city registration; optional rig registration; example role prompts; mirror set up referencing main. Idempotent. Implement, run/pass, commit `feat(bash): setup`.

---

## Phase 5 — `cursor` + `opencode` adapters (full-impl breadth)

Goal: the other two runtime adapters so `gork-bash` covers the whole spec. Milestone: spawn lifecycle green against all three stubs; manual real smoke authorized for all three.

### Task 5.1: cursor adapter
- [ ] `lib/runtime/cursor.sh` + `cases/50-cursor.sh`: launches bare `cursor-agent` (never `-p`); pre-trusts via `~/.cursor/projects/<sanitized>/.workspace-trusted`; paste-inject after input-ready (poll ≤45s, extend while trust progresses), literal then SEPARATE Enter. Assert argv/trust-file via dry-run + stub. Commit `feat(bash): cursor runtime adapter`.

### Task 5.2: opencode adapter
- [ ] `lib/runtime/opencode.sh` + `cases/51-opencode.sh`: writes `<worktree>/.opencode/agents/<role>.md` + `opencode.json` (permission.question: deny + external_directory allowlist); launches `opencode --agent <role>` (no skip-permissions flag); no hardcoded host. Assert via dry-run + stub. Commit `feat(bash): opencode runtime adapter`.

---

## Phase 6 — Real-spawn smoke + finalize

- [ ] **6.1 Real smoke script** `conformance/smoke-real.sh` (manual, not in `run.sh`): spawns a live runtime (`--runtime` selectable; all three authorized), waits for input-ready, sends a trivial first turn, asserts the pane went non-idle then idle, `close`s. Documented as flaky/manual.
- [ ] **6.2 README** `impls/bash/README.md`: deps (`git tmux yq jq bash>=4`), build/install (symlink `bin/gork` → `gork-bash`), `conformance/run.sh` usage, the macOS bash-3.2 finding.
- [ ] **6.3 Full suite green:** `bash conformance/run.sh` → 0 failures across all cases. Record cold-start `time gork list` p50 and LOC for the scorecard. Commit `docs(bash): readme + scorecard notes`.

---

## Self-Review (completed during planning)

- **Spec coverage:** every `SPEC.md` command maps to a task — spawn(2.4) list(1.3) send(3.2) kill(4.1) close(3.3) usage(4.3) watch(4.2) whoami(1.2) setup(4.4); composition(2.2) identity-env(2.4) exit-codes(matrix, all cases) adapters(2.3/5.1/5.2) mirror/worktree(2.1) classifier(3.1) dry-run(2.4). The removed `~/.claude.json` line is explicitly *not* implemented (2.3 note).
- **Type/name consistency:** function names referenced across tasks (`normalize_slug`, `session_name`, `parse_session`, `pane_state`, `compose_prompt`, `worktree_add_detached`, `list_windows`, `cc_build_argv`) are each defined once in their owning lib and used consistently.
- **Placeholders:** none — repetitive command bodies are specified by exact behavior + exact cases + exit codes; foundational/subtle code is shown in full.
- **Open seams to settle during execution:** exact `--settings <fleet-settings>` path source (config key); `usage` `/usage` parse format (pin against current claude output during 4.3). Both noted, neither blocks earlier phases.
