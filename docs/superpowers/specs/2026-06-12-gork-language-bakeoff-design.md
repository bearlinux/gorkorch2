# gork — Multi-Language PoC Bake-Off (design)

- **Date:** 2026-06-12 (design); outcome updated 2026-06-13
- **Status:** built — see **§0 Final outcome**. Production pick pending meatbag lock.
- **Source of truth:** [`SPEC.md`](../../../SPEC.md) — no implementation may invent behavior not in the spec.
- **Decides:** which language to build the production `gork` in, while keeping ≥1 runner-up viable against the spec.

## 0. Final outcome (2026-06-13)

The bake-off ultimately built **five** implementations — Bash, Go, Java 25/GraalVM,
**Kotlin/GraalVM, and Python** (the last two added during the run) — and every one
was taken to the **full spec surface** (all 9 commands + all 3 runtime adapters)
**plus the 9 closed MUST/SHOULD gaps**. The tiered "vertical" scope described in
§1–§4 below was the *initial* plan; the Go/Java verticals were expanded to full and
Kotlin/Python were added, so the per-impl vertical/deferred framing below is
historical. All five pass the shared **22-case** conformance suite (and the manual
real-spawn smoke), giving **~100% MUST / ~100% SHOULD** coverage at parity. All five
also ship a uniform `-h`/`--help` facility — top-level help plus per-command help,
byte-identical across impls, written to stdout with exit 0, documenting the
prompt-layer model (incl. `repo = <worktree>/AGENTS.md`); case `30-help` locks it.
(Closing this also surfaced and fixed a pre-existing bug: the Python *source* form
resolved its bundled `config/` via `abspath(__file__)`, which broke when invoked
through a PATH symlink — now `realpath`, matching the other launchers, so the source
form is 22/22 too.)

### Corrected scorecard (full surface + all gaps; measured 2026-06-13)

| Metric | bash | go | java (native) | kotlin (native) | python |
|---|---|---|---|---|---|
| Deploy artifact | source script | 3.96 MB binary | ~15 MB binary | ~15.7 MB binary | 8.5 MB frozen / source |
| Runtime deps (beyond git/tmux) | `yq`, `bash≥4` | none | none | none | none (frozen) / `python3`+PyYAML |
| Cold start `gork list` p50 | ~4.7 ms | ~3.8 ms | ~3.7 ms | ~3.7 ms | ~32 ms src / ~74 ms frozen |
| LOC (9 cmds + 3 adapters + gaps + help) | 991 | 1633 | 1365 | **937** | 1032 |
| Build | none | ~2.2 s cold / 30 ms inc | native ~23–35 s | native ~28–30 s | none / ~5 s frozen |
| Toolchain | — | go | GraalVM | GraalVM + kotlinc | python (+pyinstaller) |
| Conformance | 22/22 | 22/22 | 22/22 | 22/22 | 22/22 |

### Recommendation

- **Production: Go** — smallest self-contained binary, fastest/simplest build,
  single toolchain, startup tied for fastest, no `set -e`-class fragility.
- **Most concise: Kotlin (937 LOC)** — ~30% less code than Java for the same
  surface and the same ~3.7 ms native startup; the meatbag's stated lean, optimizing
  for code-to-live-in over deploy/build cost. Costs a second toolchain + slowest build.
- **Python** trails on startup (~32–74 ms vs ~3.7 ms) — fine unless tight-loop
  latency matters.
- **Hedge:** keep **Bash** as the synced reference/oracle (it seeded the suite and
  is the most hot-fixable), or whichever runner-up the meatbag prefers.

Production language + hedge are the meatbag's call (still open).

## 1. Objective

Build the same end-to-end vertical slice of `gork` (the `<cli>` of the gorkorch2
spec) in **three languages**, measure them against a fixed scorecard, and pick a
production language. Because we also want a hedge (keep a runner-up in sync), the
load-bearing artifact is a **language-neutral conformance suite** every
implementation must pass — so "still conformant" is a CI fact, not a hope.

This is a *decision* exercise, not a product. The **common comparison surface** is
a small e2e vertical slice (§4.1) that exercises every language-discriminating
axis; the head-to-head scorecard is computed on it. Scope is **tiered per impl**
(revised 2026-06-12 per meatbag direction): **Bash** is built to the **full** spec
surface as the reference/oracle, **Go** gets the vertical, and **Java** follows
with the same vertical. See §4.

## 2. Candidate set

Three implementations, cardinality **3** (one per language). Each owns its source
tree, build, and a distinctly-named artifact; each depends on `SPEC.md` (contract),
the conformance suite (validation), and the host tools `git`/`tmux`/`jq`/`yq`.

| Impl | Artifact | Role in the bake-off |
|---|---|---|
| **Go** | `gork-go` | Minimal-friction native binary — the frontrunner/baseline for this workload |
| **Java 25 / GraalVM native-image** | `gork-java` | The JVM bet: rich type system (records, sealed + pattern matching), first-class single-toolchain native-image, LTS stability |
| **Bash** | `gork-bash` | Scripting lower-bound — calibrates what the compiled languages actually buy |

**Scope per impl (revised 2026-06-12 per meatbag direction):** **Bash → full spec**
(all commands, all three runtime adapters) — the reference implementation and
conformance oracle; **Go → the e2e vertical** (§4.1) — the common head-to-head
surface; **Java → the same vertical, after Go**. All three runtimes
(claude-code / cursor / opencode) are authorized for real spawn testing.

### Why these three, and why not the others

The hard filter is **no language-package-registry resolution at deploy** (no
pip/npm/Maven/`@Grab`); build-machine deps are unrestricted; a frozen binary is
acceptable (the meatbag does not require in-place editing); target is a base
Linux/Mac box that already has `git`+`tmux` (so `+jq`/`yq` is marginal).

- **Groovy `@Grab`** — cut. `@Grab` fetches dependencies over the network at first
  run; violates the deploy filter by construction. Its distinctive appeal
  (no-build scripting) is exactly what the constraint kills.
- **TypeScript (Bun `--compile`)** — cut from the trio. Produces a self-contained
  binary, but ~50–90 MB (bundles the runtime) and its differentiator (JS/TS
  velocity) doesn't add a *distinct* bet next to Go once edit-in-place is off the
  table. Re-add later only to *quantify* binary-size friction.
- **Python (Nuitka)** — cut from the trio. Python's one distinctive advantage here
  was ship-editable-source; the meatbag explicitly does not need in-place updates,
  which deletes that edge. As a pure compiled binary it is the biggest and
  slowest-starting of the producers, with familiarity as its only remaining draw.
- **Kotlin vs Java for the JVM slot** — Java 25 chosen. The Kotlin advantages that
  mattered "a few years ago" (concise data modeling, sealed hierarchies, terse
  `main`) have largely landed in Java 21/25 (records, sealed + pattern-matching
  switch, JEP 512 instance-`main`/compact source files). Kotlin's residual edge is
  compiler-enforced null-safety and tighter glue syntax; Java's edge is being the
  *native* GraalVM language (one less toolchain layer) with LTS stability — which
  fits the "stable and clean" goal. The bake-off's question ("is a rich JVM
  language worth the build weight vs Go?") is answered about equally by either, so
  the cleaner single-toolchain representative wins the slot.

## 3. Naming

- **`<cli>` = `gork`** — the fork's chosen CLI name. All composed prompts and the
  self-close contract (`SPEC.md` "instruct roles to `<cli> close`") use `gork`.
- The three competing builds are stored as `gork-go` / `gork-java` / `gork-bash`
  so they coexist on one box. For any given test or bake-off run, the harness
  symlinks the impl-under-test to **`gork`** on a run-local `PATH`. Role prompts
  therefore stay impl-agnostic — they always say `gork`, never `gork-go`. The
  `-lang` suffix is a bake-off convention, not part of the contract.

## 4. Scope

### 4.1 Common vertical (all impls)

The head-to-head surface every impl builds: the **spawn lifecycle**, baseline
runtime **claude-code**. cursor/opencode add adapter breadth but no new *language*
signal at the vertical level.

**In scope (5 commands):**

| Command | Why it's in (discriminating axis) |
|---|---|
| `spawn <role> <slug>` | The whole orchestration: slug normalization, repo/branch/model resolution (CLI > config), city-dir mirror + `git worktree add --detach`, prompt composition (user→city→role→rig/repo concat, blank-line joined, missing layers skipped), identity-env injection (`AGENT_ROLE/SLUG/SESSION/CITY`), `tmux new-window -d` with `-e KEY=VALUE`, claude-code launch argv, file-path prompt delivery (not argv), paste-inject first turn (literal + separate Enter), in-pane bypass-permissions auto-accept, `--dry-run`, `--reuse-worktree`. Exit `0/2/3/4/5`. |
| `list [--output json\|table]` | Read live tmux windows in the `<city>` session; emit the canonical `{session, windows[]}` envelope; exit `0` on empty. JSON-out. Exit `0/2`. |
| `send <session> <text>` | Runtime-aware pane mid-turn classifier (regex over `capture-pane`); refuse mid-turn, `--force-mid-turn` override. Exit `0/2/3/4`. |
| `close [session]` | `$TMUX_PANE` self-resolution (None on ambiguity → refuse), chdir-out-before-`git worktree remove`, persistent-role worktree retention. Exit `0/2/3/4`. |
| `whoami [--output json\|table]` | Identity resolution via `$TMUX_PANE`, split window name on first `_`. Exit `0/2/4`. |

### 4.2 Bash full-impl extension

Bash additionally implements the rest of the spec surface — `kill`, `usage`,
`watch`, `setup`, and the **cursor + opencode** runtime adapters — making it the
complete reference implementation and the conformance oracle. All three runtimes
(claude-code / cursor / opencode) are authorized for its real-spawn testing.

### 4.3 Deferred for Go / Java

The §4.2 surface is deferred for the compiled impls until the language is chosen.
Go and Java stay at the §4.1 vertical for the bake-off; Java is built after Go.

### 4.4 Build order

1. **Bash, full spec (§4.1 + §4.2)** — fastest to iterate (no compile,
   edit-in-place), so it surfaces spec ambiguities first and becomes the
   reference/oracle that seeds the conformance suite.
2. **Go, vertical (§4.1)** — first serious compiled contender, validated green
   against the conformance suite.
3. **Java, vertical (§4.1)** — second compiled contender, after Go.

The head-to-head decision is made on the common vertical once Go (and later Java)
are green; Bash's full impl is the completeness proof and conformance oracle.

## 5. Testing strategy

Two layers. The first is the conformance contract; the second is the realism check.

### 5.1 Conformance core (deterministic, CI-able) — cardinality 1

A **language-neutral black-box suite** (`conformance/`) that runs any impl by the
`gork` symlink and asserts behavior. It uses a **stub runtime** — a fake runtime
that is just `sleep`/`cat` occupying the pane — so the suite drives the *real*
worktree + tmux + prompt-composition + env + close lifecycle with zero claude
flakiness. It asserts:

- the exit-code contract across every command (the machine interface — the single
  most important thing to pin: `3` = precondition refused, `4` = not found, etc.);
- `list --output json` shape, additive-only envelope, `0`-on-empty;
- `spawn --dry-run` plan content (worktree add, tmux, env, model, first turn, each
  prompt layer path + resolved?) and that it touches nothing;
- the real lifecycle against the stub: worktree created under `<city-dir>`, window
  named `<role>_<slug>`, identity env present, prompt composed from layers,
  `close` chdir-out + worktree removal (and retention for persistent roles).

The stub runtime (cardinality 1) is shared by all impls — it is the single source
of truth for "what a runtime pane looks like" in tests.

### 5.2 Real-spawn smoke (the realistic e2e) — manual

Spawns a **live runtime** and tears it down — proving paste-inject timing and the
in-pane bypass-permissions auto-accept work for real. All three runtimes
(claude-code / cursor / opencode) are authorized; Bash's full impl exercises all
three, the Go/Java vertical exercises at least claude-code. Flaky by nature; run
by hand, not in the gating suite.

## 6. Config format + schema

`SPEC.md` mandates a defined config schema (city + rig) but leaves the format open.

- **Format: YAML** — comments and readability for hand-authored config.
- **Parsing: idiomatic per language** (Go `yaml.v3`, Java a YAML lib via build dep,
  Bash `yq`). Build-machine deps are free and the bake-off is *about* ergonomics,
  so we surface config-handling as a scored axis rather than hide it behind a
  uniform `yq` shell-out.
- **Cardinality:** city config **1 per deployment**; rig config **N per city** (one
  per consumer repo). The schema is the contract; keys named in `SPEC.md` are
  illustrative. The minimal schema the slice needs: roles (name, ephemeral?,
  persistent?, runtime, default first-turn, prompt-layer selection/order), repo
  paths + default branch, model aliases, runtime idle/mid-turn patterns.

## 7. Scorecard

Each impl scored per axis; **deploy-friction and cold-start weighted highest**
(they were the originating constraints), the rest secondary.

| Axis | Weight | Measured by |
|---|---|---|
| Deploy friction | high | artifact form, size, what must be on target, cross-build to Linux+Mac |
| Cold start | high | `time gork list` p50 over N runs (matters for deacon/watch loops) |
| Dev ergonomics | med | LOC; how cleanly it models the runtime-adapter union + exit-code outcomes |
| Robustness | med | passes conformance; exit-code correctness; error-path handling (e.g. `set -e` foot-guns) |
| Maintainability | med | testability, readability, null-safety/typing, how it ages |
| Build toolchain weight | low | build time + toolchain setup (a *dev* cost; waived as a *deploy* cost) |

## 8. Repo layout

```
SPEC.md                          # source of truth
docs/superpowers/specs/          # this design doc + future specs
impls/
  go/                            # -> gork-go
  java/                          # -> gork-java
  bash/                          # -> gork-bash
conformance/
  run.sh                         # runs the suite against the `gork` symlink
  cases/                         # black-box assertions
  stub-runtime/                  # fake runtime (sleep/cat) for deterministic lifecycle tests
```

## 9. Definition of done (when do we have a decision?)

1. **Bash (full)** passes conformance and the real-spawn smoke across all three
   runtimes.
2. **Go (vertical)** passes conformance and the claude-code smoke; **Java
   (vertical)** follows.
3. The scorecard is filled with measured numbers (sizes, cold-start p50, LOC) on
   the common vertical.
4. A short recommendation is written: production pick + which runner-up to keep in
   sync, reasoning tied to the scorecard.

## 10. Risks / open notes

- **macOS bash 3.2** — ships without `declare -A`; the Bash impl either targets 3.2
  or requires `brew install bash`. This *is* a finding (a friction data point), not
  a blocker.
- **GraalVM reflection** — `gork-java` keeps the closed-world happy via Picocli's
  native support (auto-generated reachability metadata) and hand-built JSON for the
  tiny `list` envelope; avoid reflection-heavy JSON libs.
- **Spec drift** — `SPEC.md:355` (`~/.claude.json` mutation) was removed during this
  brainstorm; in-pane auto-accept is now the sole claude-code trust mechanism. Any
  further behavior questions resolve against `SPEC.md`, never an impl.
