# gork-go Vertical Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Build `gork-go`, a Go implementation of the §4.1 vertical slice (spawn, list, send, close, whoami; claude-code runtime), passing the **same** `conformance/run.sh` cases the bash impl passes — `00 11 12 23 24 31 32`.

**Architecture:** A single `package main` binary under `impls/go/` (one file per command + focused helper files, mirroring the bash layout). It honors the identical runtime contract: the same env vars (`GORK_CONFIG`, `GORK_CITY`, `GORK_CITY_DIR`, `GORK_TMUX_SOCKET`, `GORK_AUTOACCEPT_TIMEOUT`), the same YAML config (parsed with `gopkg.in/yaml.v3` — a build-time dep; the binary is hermetic), the same `{session,windows[]}` JSON, the same exit codes. It shells out to `git`/`tmux` exactly like bash.

**Tech Stack:** Go 1.25 (native binary), `gopkg.in/yaml.v3`, system `git`/`tmux`. Acceptance = the shared black-box conformance suite, run with a case filter.

---

## Acceptance contract (the spec)

`gork-go` is done when:
```bash
go build -o impls/go/gork ./impls/go
bash conformance/run.sh "$PWD/impls/go/gork" "00 11 12 23 24 31 32"
```
exits 0 (all those cases green). The cases assert observable behavior — JSON shape, exit codes, worktree/window/file side effects — so Go need only reproduce the bash impl's behavior. Read each target case and the matching `impls/bash/...` file as the reference.

The exit-code matrix, output discipline (JSON→stdout, prose→stderr), and runtime contract are identical to `docs/superpowers/specs/2026-06-12-gork-language-bakeoff-design.md` and `SPEC.md`. Out of vertical scope (no Go code): `kill watch usage setup`, cursor/opencode adapters.

## File structure (locked)

```
impls/go/
  go.mod go.sum
  main.go        # dispatcher: subcommand -> handler; maps returned exitError to os.Exit
  core.go        # exit codes, errorf(code,...), warn/jsonEscape
  config.go      # yaml.v3 load; cfg.get(keys...)/list(keys...)/resolve(cli,def,keys...); expandTilde
  naming.go      # normalizeSlug, sessionName, parseSession
  tmuxx.go       # t(args...), ensureSession, listWindows, capture, sendText, pasteInject, windowExists, resolveWindow, paneWindowName
  gitx.go        # mirrorPath, ensureMirror, ffCheck, worktreeAddDetached, worktreeRemove
  prompt.go      # layerPath, composePlan, composePrompt
  classify.go    # paneState
  runtime.go     # ccPromptPath, ccBuildArgv, ccEnv, ccPostSpawn (claude-code)
  spawn.go list.go send.go close.go whoami.go
```

## Conventions

- **Exit codes:** `core.go` defines `exOK=0 exGeneric=2 exRefused=3 exNotFound=4 exDrift=5`. Commands return an `*exitErr{code,msg}`; `main` prints msg to stderr and `os.Exit(code)`. Unhandled panic → exit 1 (reserved).
- **Subprocess:** a helper `run(name, args...) (stdout string, err error)` wrapping `exec.Command`; stderr discarded unless needed. tmux calls go through `t(...)` which prepends `-L $GORK_TMUX_SOCKET`.
- **TDD loop:** after each task, build and run the targeted conformance case(s); watch fail→pass; commit. Commit trailer: `Co-Authored-By: Claude Opus 4.8 (1M context) <noreply@anthropic.com>`.

---

## Phase G0: module, dispatcher, core, case-filter → case `00`

### Task G0.1: case-filter in the shared runner
**Files:** Modify `conformance/run.sh`

- [ ] **Step 1:** add an optional 2nd arg = space-separated filter tokens; a case runs if its basename contains any token (empty filter = all). Replace the loop guard:

```bash
IMPL_BIN=${1:-$ROOT/impls/bash/bin/gork}
CASE_FILTER=${2:-}
...
for c in "$ROOT"/conformance/cases/*.sh; do
  [[ -e "$c" ]] || continue
  if [[ -n "$CASE_FILTER" ]]; then
    keep=0; for tok in $CASE_FILTER; do [[ "$(basename "$c")" == *"$tok"* ]] && keep=1; done
    [[ $keep -eq 1 ]] || continue
  fi
  ...
```

- [ ] **Step 2:** verify bash still green and filter works:
  `bash conformance/run.sh "" "00 11"` → runs only smoke+whoami, exits 0.
- [ ] **Step 3:** commit `test(conformance): optional case-filter arg for vertical impls`.

### Task G0.2: module + core + dispatcher
**Files:** Create `impls/go/go.mod`, `impls/go/core.go`, `impls/go/main.go`

- [ ] **Step 1 — `go.mod`:**
```
module gork

go 1.25

require gopkg.in/yaml.v3 v3.0.1
```

- [ ] **Step 2 — `core.go` (complete):**
```go
package main

import (
	"fmt"
	"os"
	"os/exec"
	"strings"
)

const (
	exOK       = 0
	exGeneric  = 2
	exRefused  = 3
	exNotFound = 4
	exDrift    = 5
)

type exitErr struct {
	code int
	msg  string
}

func (e *exitErr) Error() string { return e.msg }
func errf(code int, format string, a ...any) *exitErr {
	return &exitErr{code: code, msg: fmt.Sprintf(format, a...)}
}

func warn(format string, a ...any) { fmt.Fprintf(os.Stderr, "gork: "+format+"\n", a...) }

func jsonEscape(s string) string {
	s = strings.ReplaceAll(s, `\`, `\\`)
	s = strings.ReplaceAll(s, `"`, `\"`)
	return s
}

// run executes a command and returns trimmed stdout. stderr is dropped.
func run(name string, args ...string) (string, error) {
	out, err := exec.Command(name, args...).Output()
	return string(out), err
}
```

- [ ] **Step 3 — `main.go` (complete):**
```go
package main

import (
	"fmt"
	"os"
)

func main() {
	args := os.Args[1:]
	if len(args) == 0 {
		fmt.Fprintln(os.Stderr, "usage: gork {spawn,send,list,kill,close,usage,watch,whoami,setup} ...")
		os.Exit(exGeneric)
	}
	cmd, rest := args[0], args[1:]
	var err error
	switch cmd {
	case "spawn":
		err = cmdSpawn(rest)
	case "list":
		err = cmdList(rest)
	case "send":
		err = cmdSend(rest)
	case "close":
		err = cmdClose(rest)
	case "whoami":
		err = cmdWhoami(rest)
	case "-h", "--help":
		fmt.Fprintln(os.Stderr, "usage: gork {spawn,send,list,kill,close,usage,watch,whoami,setup} ...")
		os.Exit(exGeneric)
	default:
		fmt.Fprintf(os.Stderr, "gork: unknown command: %s\n", cmd)
		os.Exit(exGeneric)
	}
	if err != nil {
		if ee, ok := err.(*exitErr); ok {
			warn("%s", ee.msg)
			os.Exit(ee.code)
		}
		warn("%s", err.Error())
		os.Exit(exGeneric)
	}
}
```

- [ ] **Step 4:** add temporary no-op stubs so it compiles (will be replaced): create `spawn.go list.go send.go close.go whoami.go` each with `func cmdX(args []string) error { return errf(exGeneric, "not implemented") }`.
- [ ] **Step 5 — build + run smoke:**
  `cd impls/go && go mod tidy && go build -o gork . && cd ../.. && bash conformance/run.sh "$PWD/impls/go/gork" "00"`
  Expected: case `00` green (no-args→2, unknown→2, usage on stderr).
- [ ] **Step 6:** commit `feat(go): module, dispatcher, core (case 00 green)`.

---

## Phase G1: config + naming + whoami + tmux + list → cases `11 12`

### Task G1.1: `config.go` (complete)
**Files:** Create `impls/go/config.go`
```go
package main

import (
	"fmt"
	"os"
	"gopkg.in/yaml.v3"
)

type config struct{ raw map[string]any }

func loadConfig() *config {
	path := os.Getenv("GORK_CONFIG")
	if path == "" {
		path = os.Getenv("HOME") + "/.config/gork/city.yaml"
	}
	c := &config{raw: map[string]any{}}
	b, err := os.ReadFile(path)
	if err == nil {
		_ = yaml.Unmarshal(b, &c.raw)
	}
	return c
}

func navigate(m map[string]any, keys []string) any {
	var cur any = m
	for _, k := range keys {
		mm, ok := cur.(map[string]any)
		if !ok {
			return nil
		}
		cur = mm[k]
	}
	return cur
}

func scalar(v any) string {
	switch t := v.(type) {
	case nil:
		return ""
	case string:
		return t
	case bool:
		if t {
			return "true"
		}
		return "false"
	default:
		return fmt.Sprint(t)
	}
}

func (c *config) get(keys ...string) string { return scalar(navigate(c.raw, keys)) }

func (c *config) list(keys ...string) []string {
	v := navigate(c.raw, keys)
	arr, ok := v.([]any)
	if !ok {
		return nil
	}
	out := make([]string, 0, len(arr))
	for _, e := range arr {
		out = append(out, scalar(e))
	}
	return out
}

func (c *config) resolve(cli string, def string, keys ...string) string {
	if cli != "" {
		return cli
	}
	if v := c.get(keys...); v != "" {
		return v
	}
	return def
}

func expandTilde(p string) string {
	if len(p) > 0 && p[0] == '~' {
		return os.Getenv("HOME") + p[1:]
	}
	return p
}
```

### Task G1.2: `naming.go` (complete)
**Files:** Create `impls/go/naming.go`
```go
package main

import "strings"

func normalizeSlug(role, slug string) string { return strings.TrimPrefix(slug, role+"_") }
func sessionName(role, slug string) string    { return role + "_" + slug }
func parseSession(s string) (role, slug string) {
	i := strings.Index(s, "_")
	if i < 0 {
		return s, ""
	}
	return s[:i], s[i+1:]
}
```

### Task G1.3: `tmuxx.go` (read helpers) + `whoami.go`
**Files:** Create `impls/go/tmuxx.go`, replace `impls/go/whoami.go`; target case `11`.

- [ ] **Step 1 — `tmuxx.go` read helpers:**
```go
package main

import (
	"os"
	"os/exec"
	"strings"
)

func socket() string {
	s := os.Getenv("GORK_TMUX_SOCKET")
	if s == "" {
		s = "default"
	}
	return s
}

func tCmd(args ...string) *exec.Cmd { return exec.Command("tmux", append([]string{"-L", socket()}, args...)...) }
func tRun(args ...string) (string, error) { out, err := tCmd(args...).Output(); return string(out), err }

func city() string {
	if v := os.Getenv("GORK_CITY"); v != "" {
		return v
	}
	return loadConfig().get("city")
}

func listWindowsRaw() string {
	out, _ := tRun("list-windows", "-t", city(), "-F", "#{window_index}|#{window_name}|#{pane_pid}")
	return out
}

func paneWindowName() (string, bool) {
	if os.Getenv("TMUX_PANE") == "" {
		return "", false
	}
	out, err := exec.Command("tmux", "display-message", "-p", "-t", os.Getenv("TMUX_PANE"), "#{window_name}").Output()
	if err != nil {
		return "", false
	}
	return strings.TrimSpace(out), true
}
```

- [ ] **Step 2 — `whoami.go` (complete):** mirror `impls/bash/commands/whoami.sh`.
```go
package main

import (
	"fmt"
	"os"
)

func cmdWhoami(args []string) error {
	output := "table"
	for i := 0; i < len(args); i++ {
		switch args[i] {
		case "--output":
			if i+1 < len(args) {
				output = args[i+1]
				i++
			}
		}
	}
	var role, slug, session, cty string
	if os.Getenv("AGENT_ROLE") != "" && os.Getenv("AGENT_SLUG") != "" {
		role, slug = os.Getenv("AGENT_ROLE"), os.Getenv("AGENT_SLUG")
		session = os.Getenv("AGENT_SESSION")
		if session == "" {
			session = sessionName(role, slug)
		}
		cty = os.Getenv("AGENT_CITY")
	} else {
		w, ok := paneWindowName()
		if !ok || !contains(w, "_") {
			return errf(exNotFound, "not inside a managed agent window")
		}
		role, slug = parseSession(w)
		session = w
		cty = city()
	}
	if output == "json" {
		fmt.Printf("{\"role\":\"%s\",\"slug\":\"%s\",\"session\":\"%s\",\"city\":\"%s\"}\n",
			jsonEscape(role), jsonEscape(slug), jsonEscape(session), jsonEscape(cty))
	} else {
		fmt.Printf("role=%s slug=%s session=%s city=%s\n", role, slug, session, cty)
	}
	return nil
}

func contains(s, sub string) bool { return len(sub) > 0 && (func() bool { for i := 0; i+len(sub) <= len(s); i++ { if s[i:i+len(sub)] == sub { return true } }; return false })() }
```
(Use `strings.Contains`; the inline `contains` shown only to avoid an extra import if preferred — prefer `strings.Contains` and import strings.)

- [ ] **Step 3:** build + `bash conformance/run.sh "$PWD/impls/go/gork" "11"` → green. Commit `feat(go): config, naming, whoami (case 11)`.

### Task G1.4: `list.go` → case `12`
**Files:** replace `impls/go/list.go`; mirror `impls/bash/commands/list.sh`.

- [ ] **Step 1:** parse `--output`; default `table`; build envelope from `listWindowsRaw()`, splitting each line on `|`, skipping empty + `_placeholder`:
```go
func cmdList(args []string) error {
	output := "table"
	for i := 0; i < len(args); i++ {
		if args[i] == "--output" && i+1 < len(args) { output = args[i+1]; i++ }
	}
	sess := city()
	var items []string
	for _, line := range strings.Split(listWindowsRaw(), "\n") {
		if strings.TrimSpace(line) == "" { continue }
		f := strings.SplitN(line, "|", 3)
		if len(f) < 3 || f[1] == "_placeholder" { continue }
		if output == "json" {
			items = append(items, fmt.Sprintf(`{"index":%s,"name":"%s","pid":%s}`, f[0], jsonEscape(f[1]), f[2]))
		} else {
			fmt.Printf("  %-3s %-24s (pid %s)\n", f[0], f[1], f[2])
		}
	}
	if output == "json" {
		fmt.Printf("{\"session\":\"%s\",\"windows\":[%s]}\n", jsonEscape(sess), strings.Join(items, ","))
	} else if len(items) == 0 {
		fmt.Printf("session: %s\n", sess)
	}
	return nil
}
```
(Note: when `--output table`, still print the `session:` header first — match bash: print header then rows. Adjust: print header before the loop for table mode.)

- [ ] **Step 2:** build + `bash conformance/run.sh "$PWD/impls/go/gork" "12"` → green (empty envelope exit 0, non-empty filtered). Commit `feat(go): list (case 12)`.

---

## Phase G2: git + prompt + claude adapter + spawn → cases `23 24`

### Task G2.1: `gitx.go`
**Files:** Create `impls/go/gitx.go`; mirror `impls/bash/lib/git.sh` (mirror clone `--reference`, `worktree add --detach`, HEAD-drift check → exDrift, `worktree remove --force || ignore`, prune). Functions: `mirrorPath(repo)`, `ensureMirror(repo,main)(string,error)`, `ffCheck(m)`, `worktreeAddDetached(m,wt,ref)error`, `worktreeRemove(m,force,wt)`.

### Task G2.2: `prompt.go`
**Files:** Create `impls/go/prompt.go`; mirror `impls/bash/lib/prompt.sh`. `layerPath(name,role,rolesDir,worktree)`, `composePlan(...)→[]string` (lines `name|path|yes|no`), `composePrompt(role,rolesDir,worktree,out)`.

### Task G2.3: `runtime.go` (claude-code)
**Files:** Create `impls/go/runtime.go`; mirror `impls/bash/lib/runtime/claude_code.sh`. `ccPromptPath(wt)`, `ccBuildArgv(session,prompt,model,cfg)[]string`, `ccEnv()[]string` (`CLAUDE_CODE_ENABLE_PROMPT_SUGGESTION=false`), `ccPostSpawn(session,timeout)` (poll capture-pane for the dialog, send `2`+Enter, else warn).

### Task G2.4: `spawn.go` + tmux write helpers → cases `23 24`
**Files:** replace `impls/go/spawn.go`; extend `tmuxx.go` with `ensureSession`, `windowExists`, `newWindow(name,cwd,env,cmd)`, `pasteInject`, `killWindow`. Mirror `impls/bash/commands/spawn.sh`.

- [ ] **Step 1:** implement arg parse (`--repo --branch --first-action --roles-dir --runtime --model --input-wait-timeout --env --switch --dry-run --reuse-worktree`), slug normalize, cli>config resolution, collision checks (window exists / worktree exists w/o reuse → exGeneric), dry-run plan (identical labels to bash so `23` matches: `session:`, `worktree:`, `branch:`, `runtime:`, `first turn:`, `role|...|yes`), real path (ensureMirror, ffCheck, worktreeAddDetached or reuse, composePrompt, ensureSession, newWindow with identity `-e` env + ccEnv + cli env, 8192-byte guard, ccPostSpawn, pasteInject first turn).
- [ ] **Step 2:** `newWindow` builds `tmux -L sock new-window -d -t city -n name -c cwd -e K=V ... <cmd>` where `<cmd>` is the argv shell-quoted into one string (Go: build with `strings.Join` of `%q`-style quoting — use a small `shQuote`).
- [ ] **Step 3:** build + `bash conformance/run.sh "$PWD/impls/go/gork" "23 24"` → green (dry-run touches nothing; lifecycle creates worktree+window, identity env via stub `.stub-env`, prompt file, collision exit 2, reuse exit 0). Commit `feat(go): spawn lifecycle + dry-run + reuse (cases 23,24)`.

---

## Phase G3: classify + send + close → cases `31 32`

### Task G3.1: `classify.go`
**Files:** Create `impls/go/classify.go`; mirror `impls/bash/lib/classify.sh`. `paneState(session,runtime,cfg)string` — capture pane; idle patterns win, then midturn → `running`, else `idle`.

### Task G3.2: `send.go` → case `31`
**Files:** replace `impls/go/send.go`; extend `tmuxx.go` with `resolveWindow(q)(name string, code int)` (none=4, ambiguous=3) and `capture(target)`. Mirror `impls/bash/commands/send.sh`: resolve window (4 on none/ambiguous), derive runtime from role, refuse mid-turn (exRefused) unless `--force-mid-turn`, else `pasteInject`. Build + run `31` → green. Commit `feat(go): send + classifier (case 31)`.

### Task G3.3: `close.go` → case `32`
**Files:** replace `impls/go/close.go`; mirror `impls/bash/commands/close.sh`: resolve target or `$TMUX_PANE` self (refuse exRefused on ambiguity), persistent check from config, chdir to city-dir, remove worktree (force) unless persistent, kill window. Build + run `32` → green. Commit `feat(go): close self-resolve + chdir-before-remove (case 32)`.

---

## Phase G4: finalize

- [ ] **G4.1 Full vertical subset green:** `go build -o impls/go/gork ./impls/go && bash conformance/run.sh "$PWD/impls/go/gork" "00 11 12 23 24 31 32"` → 7/7. Record binary size (`ls -la`) and cold-start (`time gork list`).
- [ ] **G4.2 README** `impls/go/README.md`: build (`go build -o gork .`), the hermetic-binary deploy story, conformance command + filter, scorecard numbers (size, cold-start, LOC) for the cross-language comparison.
- [ ] **G4.3 Commit** `docs(go): readme + scorecard`. PR `agents/impl-go` → `agents/lang-bakeoff-design`.

---

## Self-Review (completed during planning)

- **Acceptance coverage:** every in-scope command maps to a phase gated on its case — whoami(G1.3/11), list(G1.4/12), spawn(G2.4/23,24), send(G3.2/31), close(G3.3/32), dispatcher(G0/00). The run-contract (env vars, YAML config, JSON envelope, exit codes) is reproduced in config.go/tmuxx.go/core.go.
- **Type/name consistency:** helper names are fixed and reused — `cfg.get/list/resolve`, `normalizeSlug/sessionName/parseSession`, `listWindowsRaw/resolveWindow/paneWindowName/ensureSession/newWindow/pasteInject`, `ccBuildArgv/ccPostSpawn`, `composePrompt/composePlan/layerPath`, `worktreeAddDetached/worktreeRemove`.
- **Placeholder scan:** foundation files (core/config/naming/main) given in full; command/helper tasks specify exact behavior + the gating case + the bash reference file. The `contains` aside in G1.3 is resolved by using `strings.Contains`.
- **Out-of-scope guard:** `main.go` routes only the 5 vertical commands; `kill/watch/usage/setup` are deliberately absent (the case-filter skips 40–51).
