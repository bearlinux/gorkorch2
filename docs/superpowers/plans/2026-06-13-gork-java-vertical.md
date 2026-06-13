# gork-java Vertical Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Build `gork-java` (Java 25, compiled to a GraalVM **native-image** binary) implementing the §4.1 vertical — spawn, list, send, close, whoami; claude-code — passing the same `conformance/run.sh` subset `00 11 12 23 24 31 32`.

**Architecture:** A single `package gork` of plain JDK classes under `impls/java/src` (one class per command + focused helpers, mirroring Go). **No build system and no external jars:** config is read by shelling out to `yq` (keeps the program reflection-free and the native-image build dependency-free — `git`/`tmux`/`yq` are already allowed system tools). Same runtime contract as every impl: same env vars, same YAML config, same `{session,windows[]}` JSON, same exit codes. Develop against a fast JVM launcher; native-image once at the end.

**Tech Stack:** GraalVM JDK 25.0.3 at `~/apps/graalvm-jdk-25.0.3+9.1` (`javac` + `native-image`), system `git`/`tmux`/`yq`. Acceptance = the shared conformance suite with the case filter.

---

## Acceptance contract

Done when, with `GRAALVM_HOME=~/apps/graalvm-jdk-25.0.3+9.1`:
```bash
bash impls/java/build.sh native
bash conformance/run.sh "$PWD/impls/java/gork" "00 11 12 23 24 31 32"   # 7/7
```
The §4.1 behavior, exit-code matrix, and contract are identical to the Go vertical (`docs/superpowers/plans/2026-06-13-gork-go-vertical.md`); the Go and bash sources are the reference. Out of scope (no Java code): `kill watch usage setup`, cursor/opencode.

## File structure (locked)

```
impls/java/
  build.sh                 # GV=${GRAALVM_HOME:-~/apps/...}; `classes` (javac) | `native` (native-image)
  gork-jvm                 # dev launcher: exec $GV/bin/java -cp classes gork.Main "$@"
  src/gork/Main.java       # dispatcher; catches ExitException -> stderr + System.exit
  src/gork/Core.java       # ExitException, EX_*, jsonEscape, sh(...) (ProcessBuilder -> stdout/rc)
  src/gork/Cfg.java        # yq shell-out: get/list/resolve; expandTilde; ypath(keys)
  src/gork/Naming.java     # normalizeSlug/sessionName/parseSession
  src/gork/Tmux.java       # t(...), ensureSession, listWindowsRaw, resolveWindow, capture, pasteInject, killWindow, windowExists, newWindow(+shQuote), paneWindowName
  src/gork/Git.java        # mirrorPath, ensureMirror, worktreeAddDetached, worktreeRemove
  src/gork/Prompt.java     # layerPath, composePlan, composePrompt
  src/gork/Classify.java   # paneState
  src/gork/Cc.java         # ccPromptPath, ccBuildArgv, ccEnv, ccPostSpawn
  src/gork/Spawn.java Lst.java Send.java Close.java Whoami.java   # one command each (static run(String[]))
  config/roles/polecat/agents.md
  .gitignore               # /gork, /classes
```

## Conventions

- **Exit codes** (`Core`): `EX_OK=0 EX_GENERIC=2 EX_REFUSED=3 EX_NOTFOUND=4 EX_DRIFT=5`. Commands throw `new ExitException(code,msg)`; `Main` prints `gork: <msg>` to stderr and `System.exit(code)`. Any other throwable → stderr + exit 2 (1 stays reserved for true crashes).
- **Subprocess:** `Core.sh(List<String> argv)` returns `{stdout, exitCode}` via `ProcessBuilder` (stderr discarded unless needed). `Tmux.t(...)` prepends `tmux -L <socket>`.
- **Config:** `Cfg.ypath(keys)` builds a yq path quoting every segment (`.["roles"]["polecat"]["runtime"]`) so hyphens like `claude-code` don't parse as subtraction; `get` runs `yq '<path> // ""' $GORK_CONFIG`, `list` runs `yq '<path>[]' ...`.
- **TDD loop:** `bash impls/java/build.sh classes` then `bash conformance/run.sh "$PWD/impls/java/gork-jvm" "<cases>"`; watch fail→pass; commit. Native-image build is deferred to J4. Commit trailer: `Co-Authored-By: Claude Opus 4.8 (1M context) <noreply@anthropic.com>`.

---

## Phase J0: build scripts + Core + Main → case `00` (JVM)

### Task J0.1: `build.sh` + `gork-jvm` + `.gitignore`
- [ ] `build.sh`:
```bash
#!/usr/bin/env bash
set -euo pipefail
DIR=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)
GV=${GRAALVM_HOME:-$HOME/apps/graalvm-jdk-25.0.3+9.1}
mode=${1:-classes}
mkdir -p "$DIR/classes"
"$GV/bin/javac" -d "$DIR/classes" $(find "$DIR/src" -name '*.java')
[[ "$mode" == native ]] && "$GV/bin/native-image" --no-fallback -cp "$DIR/classes" gork.Main -o "$DIR/gork"
echo "build $mode ok"
```
- [ ] `gork-jvm`:
```bash
#!/usr/bin/env bash
DIR=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)
GV=${GRAALVM_HOME:-$HOME/apps/graalvm-jdk-25.0.3+9.1}
exec "$GV/bin/java" -cp "$DIR/classes" gork.Main "$@"
```
- [ ] `.gitignore`: `/gork` and `/classes`. `chmod +x build.sh gork-jvm`. Commit `feat(java): build scripts (jvm launcher + native-image)`.

### Task J0.2: `Core.java` + `Main.java`
- [ ] `Core.java`: `EX_*` constants; `ExitException extends RuntimeException {int code;}`; `jsonEscape`; `record Proc(String out,int rc)`; `sh(List<String>)` and `shOut(String...)`.
- [ ] `Main.java`: switch on argv[0] over `spawn/list/send/close/whoami`; no-arg/`-h`/unknown → usage to stderr + exit 2; catch `ExitException` → `System.err.println("gork: "+msg)` + `System.exit(code)`.
- [ ] Temporary stubs: `Spawn/Lst/Send/Close/Whoami` each `static void run(String[] a){ throw new ExitException(EX_GENERIC,"not implemented"); }`.
- [ ] Build + `bash conformance/run.sh "$PWD/impls/java/gork-jvm" "00"` → green. Commit `feat(java): Core + dispatcher (case 00, jvm)`.

---

## Phase J1: Cfg + Naming + Whoami + Tmux(read) + List → cases `11 12`

- [ ] **J1.1 `Cfg.java`:** `loadPath()` (`GORK_CONFIG` or `~/.config/gork/city.yaml`); `ypath(String...)`; `get(String...)` → `shOut(GV-independent: "yq", ypath+" // \"\"", path)` trimmed; `list(String...)` → yq `<path>[]` split on newline (drop blanks); `resolve(cli,def,keys...)`; `expandTilde`. Verify the `yq` path form against the harness config (`.["city"]`, `.["roles"]["polecat"]["ephemeral"]`, `.["runtimes"]["claude-code"]["idle_patterns"][]`).
- [ ] **J1.2 `Naming.java`:** mirror Go.
- [ ] **J1.3 `Tmux.java` (read side) + `Whoami.java`:** `socket()`, `t(args)`, `city()` (`GORK_CITY` env else `Cfg.get("city")`), `listWindowsRaw()`, `paneWindowName()` (plain `tmux display-message` via `$TMUX_PANE`). Whoami mirrors Go: identity env first, else `$TMUX_PANE`→window name→`parseSession`; `--output json|table`; not-managed → `EX_NOTFOUND`. Build + run `11` → green.
- [ ] **J1.4 `Lst.java`:** `--output` parse; build `{session,windows[]}` from `listWindowsRaw()` splitting `|`, skipping blank + `_placeholder`; table header `session: <city>`. Build + run `12` → green. Commit `feat(java): config(yq), naming, whoami, list (cases 11,12)`.

---

## Phase J2: Git + Prompt + Cc + Spawn → cases `23 24`

- [ ] **J2.1 `Git.java`:** `mirrorPath`, `ensureMirror` (`git clone -q --reference main main mirror` if absent), `worktreeAddDetached` (resolve `ref^{commit}` then `origin/ref^{commit}`; `worktree add --detach`; HEAD-drift → `EX_DRIFT`), `worktreeRemove` (best-effort `--force` + prune).
- [ ] **J2.2 `Prompt.java`:** `layerPath` (role→rolesDir/role/agents.md, repo→worktree/AGENTS.md, user/city→cfg layer_files or defaults), `composePlan` (`    name|path|yes|no`), `composePrompt` (read present layers, blank-line join, write).
- [ ] **J2.3 `Cc.java`:** `ccPromptPath` (`<wt>/.gorkorch/.spawn/system-prompt.md`), `ccBuildArgv` (bin from `runtimes.claude-code.bin` default `claude`; `--dangerously-skip-permissions --disallowedTools AskUserQuestion [--settings] --name <session> --append-system-prompt-file <path> [--model]`), `ccEnv` (`CLAUDE_CODE_ENABLE_PROMPT_SUGGESTION=false`), `ccPostSpawn` (poll capture-pane ≤`GORK_AUTOACCEPT_TIMEOUT` for the dialog → send `2`+Enter; else warn).
- [ ] **J2.4 `Tmux` write side + `Spawn.java`:** `ensureSession`, `windowExists`, `newWindow(name,cwd,env,argv)` (build `tmux ... new-window -d -t city -n name -c cwd -e K=V ... <shJoin(argv)>`, 8192-byte guard), `pasteInject`, `shQuote/shJoin`. Spawn mirrors Go: arg parse, slug normalize, cli>config resolution, runtime must be `claude-code`, collision checks (window/worktree → `EX_GENERIC`), `--dry-run` plan with the **exact byte-labels** the Go/bash plan prints (so case `23` matches), real path (ensureMirror, worktreeAddDetached or reuse, composePrompt, ensureSession, newWindow with identity+cc+cli env, ccPostSpawn, pasteInject). `rolesDir` default = `<dir of executable>/config/roles` (works for both `gork-jvm` and native `gork`, which both sit in `impls/java`). Build + run `23 24` → green. Commit `feat(java): git, prompt, claude adapter, spawn (cases 23,24)`.

> **rolesDir note:** under `gork-jvm`, `dir(executable)` resolves via a system property; simplest portable approach: default rolesDir to `${GORK_ROLES_DIR:-<impls/java>/config/roles}` where the impl dir is found relative to the launcher. Set it from `build.sh`/`gork-jvm` by exporting `GORK_ROLES_DIR="$DIR/config/roles"`, and have the native build embed the same default via an env the wrapper sets. If env-less native invocation is needed, fall back to the cwd-independent path baked at build time is out of scope — the conformance harness invokes via the provided path and we export `GORK_ROLES_DIR` from the launchers.

---

## Phase J3: Classify + Send + Close → cases `31 32`

- [ ] **J3.1 `Classify.java`:** `paneState(session,runtime)` — capture pane; idle patterns win, then midturn → `running`, else `idle`.
- [ ] **J3.2 `Send.java`:** parse `--force-mid-turn`/`--`; resolve window (none/ambiguous → `EX_NOTFOUND`); runtime from role; refuse mid-turn (`EX_REFUSED`, busy snippet) unless force; else `pasteInject`. Build + run `31` → green.
- [ ] **J3.3 `Close.java`:** target or `$TMUX_PANE` self (ambiguous → `EX_REFUSED`); persistent from config; chdir to city-dir (`System.setProperty("user.dir", ...)` is insufficient for child git — instead pass `-C`/run git from cityDir via ProcessBuilder.directory); remove ephemeral worktree (force) unless persistent; kill window. Build + run `32` → green. Commit `feat(java): classify, send, close (cases 31,32)`.

> **chdir note:** Java can't truly `chdir` the process. `worktreeRemove` already runs `git -C <mirror> worktree remove <wt>` (not from inside the worktree), so the "chdir out before remove" requirement is satisfied structurally — git is never invoked with cwd inside the worktree. No `user.dir` hack needed.

---

## Phase J4: native-image + finalize

- [ ] **J4.1** `bash impls/java/build.sh native` → `impls/java/gork`. If native-image flags a reachability issue (shouldn't — no reflection), add `--no-fallback` is already set; capture any needed `-H:` flag in build.sh.
- [ ] **J4.2** `bash conformance/run.sh "$PWD/impls/java/gork" "00 11 12 23 24 31 32"` → 7/7 on the **native** binary.
- [ ] **J4.3** Record binary size, native build time, cold-start `gork list` p50, LOC. `README.md` with the cross-language scorecard row (vs bash, go). Commit `feat(java): native-image build + readme + scorecard`. PR `agents/impl-java` → `agents/lang-bakeoff-design`.

---

## Self-Review (completed during planning)

- **Acceptance coverage:** dispatcher(J0/00), whoami(J1.3/11), list(J1.4/12), spawn(J2.4/23,24), send(J3.2/31), close(J3.3/32); native binary validated at J4.2. Contract (env, yq config, JSON, exit codes) in Core/Cfg/Tmux.
- **Java-specific risks resolved inline:** (1) no chdir — git always runs with `-C <mirror>`, never inside the worktree, so remove-before-kill ordering holds without a real chdir; (2) rolesDir via `GORK_ROLES_DIR` exported by the launchers; (3) native-image stays config-free by avoiding reflection (pure ProcessBuilder + java.nio + String).
- **Placeholder scan:** helper/command tasks specify exact behavior + gating case + Go/bash reference; foundation conventions (exit codes, sh, ypath) are concrete.
- **Out-of-scope guard:** Main routes only the 5 vertical commands.
- **Toolchain:** verified — `javac`/`native-image` 25.0.3 present; hello-world native build succeeded (~14s, 6.4MB).
