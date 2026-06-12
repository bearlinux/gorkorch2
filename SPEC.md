# gorkorch — Clean-Room SPEC

> **Purpose.** This is a single-file, implementation-free specification of
> gorkorch: a daemon-free kit for spawning and coordinating LLM coding-agent
> sessions in git worktrees + tmux. It is written so a fresh implementation
> can be built *from this file alone*, without reading the existing gorkorch
> tree. It captures (1) the CLI command surface, (2) how the system prompt is
> composed ("city + rig"), (3) the role taxonomy, and (4) a reviewable
> top-to-bottom MUST/SHOULD inventory of every normative decision found in the
> source project's docs, ADRs, code, and issue beads.
>
> **Status.** Inventory snapshot. The meatbag reviews this file before any
> implementation bead is filed. Nothing here is built yet.

---

## 0. Reading guide & conventions

### 0.1 Placeholders (forkable from birth)

This spec carries **no deployment-specific identity**. Every site value is a
placeholder the fork supplies from its own config:

| Placeholder | Meaning |
|---|---|
| `<repo-root>` | absolute path of a checked-out repo on this host |
| `<target-repo>` | the consumer repo an agent works against |
| `<host>` | a hostname / apex domain / cluster node |
| `<forge-url>` | base URL of the git forge (PR API) |
| `<model>` | an LLM model id / alias (resolved from config, never hardcoded in code) |
| `<prefix>` | an issue-tracker project prefix (the bead-id namespace) |
| `<branch>` | a git branch / ref name |
| `<slug>` | a short session identifier (usually the bead id minus prefix) |

gorkorch's **own internal names are kept verbatim** — they *are* the spec:
role names (`polecat`, `reviewer`, …), CLI verbs (`spawn`, `send`, …), file
paths inside the repo (`roles/<role>/prompt.md`, `agent_spawn/…`), branch-prefix
conventions (`agents/polecat/*`, `docs/*`), label keys, and ADR numbers.

### 0.2 MUST vs SHOULD

- **MUST** — a load-bearing invariant the reimplementation cannot violate
  without breaking a contract, a safety property, or fleet coordination.
- **SHOULD** — a strong convention/heuristic/recommendation; deviations are
  allowed with cause but the default is to follow it.

Each inventory line states **one** decision and cites its source at the end:
`(doc: <file[:§]>)`, `(code: <file[:symbol]>)`, `(adr: NNNN)`, or
`(bead: <prefix>-XXXX)`. A line attested by several sources cites them all.

### 0.3 Clean-room boundary

The agent that produced this spec read the **entire** source project. The
implementation agent reads **only this spec**. If a decision is not on a line
below, it is out of scope until the meatbag adds it.

---

## 1. System overview

gorkorch is **phase-1 ergonomics**, not a controller. The design axioms:

- **No daemon. No supervisor. No local bead store.** A session is a tmux
  window; an agent works in an isolated git worktree; inter-session "nudges"
  are `tmux send-keys`. (doc: README.md)
- **The directory is the schema.** A role is a directory under `roles/`; a
  runtime is a module under `agent_spawn/runtimes/`. Adding either is a
  filesystem act, not a registration/migration step. (doc: README.md, runtime-evaluation.md)
- **An LLM "deacon" plays the reconciler** that a controller daemon would play
  in a heavier system: it scans tracker state and dispatches ephemeral agents.
  (doc: gorkorch-vs-gascity.md, deacon.md)
- **Orchestration code carries zero deployment identity.** All site-specific
  values live in configuration; the "fork test" (run unchanged on a new
  deployment with config-only edits) must pass. (adr: 0004)
- **Work is tracked as issues (beads)** in a shared external tracker; one
  bead per worker session; relationships via dependency edges. (doc: gorkorch-vs-gascity.md)

### 1.1 The lifecycle in one paragraph

A spawn creates `<target-repo>/.agents/<role>-<slug>/` (a detached-HEAD
worktree) + a tmux window in the shared `agents` session + a runtime process
(Claude Code / cursor / opencode) whose **system prompt is composed at spawn
time** and whose **first user turn** points at the assigned bead. A **polecat**
executes one bead, opens a PR, and supervises its own **reviewer** to a
SHIP/REJECT/QUESTION verdict. The **refinery** batches reviewer-approved,
integration-green candidates and fast-forwards the integration base. The
**deacon** keeps a pool of polecats dispatched and routes events to the
**mayor** (planner) and **architect** (ADR drafter). **crew** is a persistent,
meatbag-driven fast-path. **decomposer** splits oversized beads into children.

---

## 2. CLI contract

The CLI is **`gagent`** (`bin/gagent` → `python3 -m agent_spawn`). It must be
named `gagent`, not `agent`, because cursor's installer claims
`~/.local/bin/agent` and would shadow it. (bead: go-8ox5; doc: README.md)

```
gagent [-h] {spawn,send,list,kill,close,usage} ...
  Spawn + manage Claude agent sessions in git worktrees + tmux.
```

### 2.1 `gagent spawn <role> <slug>`

Create a worktree + tmux window + runtime session.

```
positional:
  role     Role name (a directory under roles/), or 'panel' to spawn a
           named panel composition (agent_spawn/panels.yaml).
  slug     Short session id; combined with role for the tmux window name +
           worktree dir. When role is 'panel', this is the panel name.

options:
  --slug-prefix PREFIX      Required for `spawn panel <name>`: prefix for each
                            member slug ({prefix}-{slot}).
  --repo REPO               Target repo path. Default: resolved from deployment
                            config (ADR-0004), not cwd.
  --branch BRANCH           Branch/ref the worktree checks out. Default:
                            repos[].default_branch from deployment config.
  --issue ISSUE             Issue id pre-loaded into the first turn.
  --task TASK               Free-text task for the first turn.
  --first-action TEXT       Prose injected as the session's first instruction.
                            Omitted for `spawn mayor` → auto-defaults to a turn
                            naming the latest role:mayor handoff doc.
  --lens LENS               Reviewer lens-scoped dispatch: injects a first-turn
                            'Review lens:' directive scoping the reviewer to ONE
                            lens (docs/lenses/<lens>.md).
  --roles-dir DIR           Directory of role prompts. Default: <repo-root>/roles.
  --switch                  Jump the attached tmux client to the new window.
                            Default off (operator view preserved).
  --dry-run                 Print the plan; touch nothing (also skips quota probe).
  --quota-min-pct N         Refuse to spawn if Claude 5h-window remaining < N%.
                            0 disables. Default 15 (claude-code only).
  --force-quota             Spawn despite low quota (warn+proceed). Also required
                            to pass --quota-min-pct under --runtime=cursor
                            (fail-closed: cursor exposes no quota probe).
  --runtime {claude-code,cursor,opencode}
                            Runtime to launch. When omitted: control_plane
                            .role_runtime in gorkorch.yaml, then the fallback.
  --model MODEL             Model override. Resolution precedence: CLI > config
                            role_runtime (runtime-matched) > runtimes.<rt>.model
                            > role-prompt frontmatter > inherited parent pane.
  --input-wait-timeout S    Seconds to wait for the TUI input-ready state before
                            paste-injecting the first turn (claude-code 15s,
                            cursor 45s defaults).
  --reuse-worktree          Respawn into an existing worktree (death-respawn);
                            skips `git worktree add`; tmux window must be absent.
```

**Exit codes:** `0` ok; `2` generic / name collision / model-unknown;
`3` a protected main checkout has divergent local work; `4` pre-spawn hook
aborted; `5` worktree-checkout drift or bead-not-found. (code: spawn.py)

### 2.2 `gagent send <session> <text>`

Deliver a prompt to a running session via tmux paste-inject.

```
positional: session (e.g. polecat-<prefix>-XXXX), text
options: --force-mid-turn   Send even if the pane shows Running (best-effort).
```

Refuses by default when the pane is mid-turn; runtime-aware liveness detection.
(code: cli.py:cmd_send, tmux.py)

### 2.3 `gagent list [--output {table,json}]`

List live agent windows in the `agents` session (index/name/cwd/pid).

### 2.4 `gagent kill [session] [--repo R] [--force] [--all-stopped]`

Tear down a window and remove its worktree (`--force` for dirty;
`--all-stopped` reaps windows whose runtime process exited).

### 2.5 `gagent close [session]`

Close a window. No arg → self-close from the calling pane; with arg → close
that window (idle-reaper / deacon use). Refuses ambiguous targets. Removes the
worktree **before** killing the pane. Ephemeral roles' worktrees are removed;
long-lived roles (`mayor`, `deacon`, `crew`) keep theirs. (code: cli.py:cmd_close)

### 2.6 `gagent usage [--timeout S]`

Probe Claude `/usage` in a throwaway tmux window; emit single-line JSON of
5-hour-window + weekly remaining percentages. Exit `0` parsed / `2` format
changed / `3` couldn't reach Claude. Used as the pre-spawn quota gate.

### 2.7 `bin/` helper tools

| Tool | Surface | Purpose |
|---|---|---|
| `agent-watch` | `agent-watch [--interval S] [--idle-threshold K] [--no-reap] [--respawn] <window>...` | Block-poll `gagent list`; exit 0 when a watched agent disappears. Each poll runs the idle-reaper and (with `--respawn`) the death-respawn poll. (code: bin/agent-watch) |
| `reviewer-verdict` | `reviewer-verdict [--bead-id ID] [--class-only]` | Parse the latest `reviewer: SHIP\|REJECT\|QUESTION` line from bead notes (latest-wins; APPROVE→SHIP, ESCALATE→QUESTION). (code: reviewer_verdict.py) |
| `close-reason-pr` | `close-reason-pr {parse,pane-ship-signal,lint-closed}` | Extract/lint the canonical `PR: <forge-url>/…` close_reason of a shipped polecat bead. (code: close_reason_pr.py) |
| `deacon-actions` | `deacon-actions [--dry-run\|--apply] [--rule-list] [--explain BEAD] [--json]` | Mechanical deacon rule engine (pool-fill + 13-rule registry); dry-run by default. (code: deacon_actions.py) |
| `deacon-dispatch-audit` | `deacon-dispatch-audit [--json]` | Queue-floor + polecat-pool audit (`unassigned_dispatchable`, `pool_gap`, `to_dispatch`). (code: deacon_dispatch_audit.py) |
| `deacon-current-log` | `deacon-current-log [--path] [--append --action … --result …] [--tail N] [--self-check]` | Append-only post-compaction action log; `--self-check` flags a dispatch stall (exit 1). (code: deacon_current_log.py) |
| `deacon-state-write` | `deacon-state-write [--show] [--set-window] [--add-dispatch] [--add-watcher] [--add-finding] [--cycle-tick]` | Mutate the deacon state JSON. (code: deacon_state.py) |
| `deacon-mayor-notify-scan` | (no args) | Emit `kind<TAB>bead<TAB>message` for events needing mayor attention; deduped. (code: deacon_mayor_notify.py) |
| `deacon-dialog-stall-scan` | (no args) | Emit live `polecat-*` windows stalled on an unanswered S#/Q# dialog. (code: bin/deacon-dialog-stall-scan) |
| `deacon-watchdog` | (env-configured) | External poller; pings the deacon when the queue floor stays non-zero. (code: bin/deacon-watchdog) |
| `deacon-remind` | (no args) | Send the pool-maintenance PRIMARY mandate to the live deacon window. (code: bin/deacon-remind) |

### 2.8 `scripts/` (ops + forge)

| Script | Purpose |
|---|---|
| `verify-placement.sh <vm> <bead>` | Assert a polecat-created VM is not on a forbidden host; tear down + file a regression bead on violation. (code: scripts/verify-placement.sh) |
| `gitbucket-{close,comment,list}-pr.sh` | Forge PR-CRUD via the forge HTTP API; never print secrets; `--dry-run` available. (code: scripts/) |
| `refinery-replay` | Re-run a candidate refinery against a known-good batch and diff merge decisions without merging. (code: scripts/refinery-replay) |
| `decision-log-digest` | Post a `dev-validated`-advance digest to the decision-log feed. (code: scripts/decision-log-digest) |
| `install/assert_canonical_source.sh`, `preserve-issues-shim.sh` | Install-time guards (canonical source; protect the `issues` CLI shim). |

---

## 3. Prompt composition ("city" + "rig")

### 3.1 City / rig mapping

The meatbag's **city** and **rig** come from the Gas City vocabulary
(doc: gorkorch-vs-gascity.md): a **City** is the top-level orchestration unit
that *owns the agents*; a **Rig** is a scoped per-repo sub-project. gorkorch
has no first-class multi-host rig today (doc: README.md "What's NOT here"), but
the **prompt-composition layering is exactly this split**:

- **City layer = fleet-owned, shared across every consumer repo.** Lives in the
  gorkorch tree under `roles/`. This is role identity + fleet conduct + runtime
  mechanics — the same for every repo the fleet coordinates.
- **Rig layer = consumer-repo-owned, one cell per (repo × role).** Lives in the
  *target* repo under `.gorkorch/role-guidelines/<role>.md`. This is the
  project's affordances: its paths, forge, validation profile, merge-gate
  exceptions. gorkorch reads it; never writes it.

### 3.2 Append order (ADR-0003 single-base + append-only overlays)

At `gagent spawn` time the system prompt is assembled, **frontmatter stripped
from every part**, in this exact order (code: prompt.py:compose_role_system_prompt;
adr: 0003):

```
  ┌─ CITY (gorkorch-owned, roles/) ───────────────────────────────┐
  1. roles/<role>/prompt.md                 ← base role identity (1 per role,
                                              runtime-agnostic: who, lifecycle,
                                              decision patterns)
  2. roles/_shared/meatbag-not-monkey.md    ← fleet principle block
     (+ roles/_shared/meatbag-not-monkey/<role>.md if present)
  3. roles/_shared/runtime/<runtime>.md     ← fleet runtime overlay (1 per
                                              runtime; absent for claude-code)
  4. roles/<role>/prompt.<runtime>.md       ← per-role runtime delta, ONLY if
                                              append-only-valid (0..1 per
                                              role×runtime)
  └───────────────────────────────────────────────────────────────┘
  ┌─ RIG (consumer-owned, <target-repo>/.gorkorch/) ──────────────┐
  5. <target-repo>/.gorkorch/role-guidelines/<role>.md            ← project
     (rendered under a "# Project guidelines (<role>)" header; 0..1 per cell)
  └───────────────────────────────────────────────────────────────┘

  NOT composed: <target-repo>/CLAUDE.md  — read by the agent at lifecycle
  step 3, never folded into the system prompt.
```

### 3.3 Where the composed prompt is delivered

- **claude-code:** written to `<worktree>/.gorkorch/.spawn/system-prompt.md`,
  passed as `--append-system-prompt-file`. (code: prompt.py, runtimes/claude_code.py)
- **cursor:** written to `<worktree>/.cursor/rules/role.md` with
  `alwaysApply: true`. (code: runtimes/cursor.py)
- **opencode:** written to `<worktree>/.opencode/agents/<role>.md` with agent
  frontmatter. (code: runtimes/opencode.py)

The runtime adapter never independently fetches guidelines — spawn passes the
composed result. (doc: role-prompt-composition.md)

### 3.4 Budgets & lints

- Each `prompt.md` and each `prompt.<runtime>.md` ≤ **6 KiB**, measured
  independently. (doc: role-prompt-composition.md; bead: go-ubqi, go-n29s)
- A runtime delta is **append-only**: no `## Lifecycle`/`## Loop` headings,
  ≤ 30 non-blank lines / 2 KiB; violating deltas are skipped at composition.
  (code: prompt.py:runtime_delta_violations; adr: 0003)
- Role prompts may contain no fenced code block > 5 lines (cite scripts, don't
  paste them). (doc: role-prompt-composition.md)
- Guidelines ≤ 200 lines / 10 KiB; `role:` frontmatter (if present) must match
  the spawn role or spawn errors. (doc: role-prompt-composition.md)
- The whole `roles/*/prompt*.md` budget is enforced by a test lint on the
  mayor-merge path so prompts cannot silently re-bloat. (doc: refinery.md; bead: go-su99)

---

## 4. Example roles

Eight seeded roles. A role is its directory under `roles/`; no registry.
(doc: README.md, gorkorch-vs-gascity.md; each role's `docs/<role>.md`)

- **polecat** — *worker (ephemeral).* Claims one bead, works in its worktree,
  writes the test first, opens a PR on `agents/polecat/<bead-id>` (or
  `docs/<bead-id>` for docs-only changes), spawns + supervises its own reviewer,
  iterates on BLOCKING findings, then exits. Repo-bound. Default tier model.
- **reviewer** — *adversarial merge-gate (ephemeral, read-only).* One per
  candidate PR per refinery batch (or per lens under fanout). Enumerates all
  findings in one pass, classifies BLOCKING vs ADVISORY, posts a single
  canonical `reviewer: SHIP|REJECT|QUESTION` verdict to bead notes (the SoT),
  drives the polecat to SHIP via `gagent send`, and signals teardown via a
  close sentinel. Premium model (never weaker than the merge gate deserves).
- **refinery** — *batch merge/validate/ship (ephemeral, one-shot).*
  Deacon-dispatched per ready batch. Scans closed/in-progress beads with pushed
  branches, dispatches reviewers (Step 1b), holds REJECT/QUESTION out, merges
  the survivor set, runs the validation profile, runs prod-shape + dual-substrate
  gates for bootstrap-critical batches, then fast-forwards the integration base
  (and `dev-validated`). Excludes `docs/**` branches. Never `--force`-pushes.
- **deacon** — *LLM reconciler / dispatcher (long-lived).* "Sync, not
  investigate." Maintains a steady-state pool of N polecats (default 6), drains
  the reviewer/architect queues, sweeps stale `in_progress` beads, classifies
  dialog-stalled polecats, respawns the refinery on stagnation, routes events to
  the mayor, and persists state across compaction.
- **mayor** — *planner / adjudicator (long-lived).* Scopes vague work into
  beads, makes architectural calls, adjudicates the merge gate (override path
  for disputed REJECTs), answers polecat structural pings as priority interrupts.
  Reads the latest handoff doc at session start. Premium / large-context model.
- **architect** — *ADR drafter (ephemeral).* Deacon-dispatched per
  `owner=architect` bead. Applies the existing-primitives + change-class lens
  fanout before drafting, opens the docs PR (mayor-gated), exits. Near
  identity-only prompt.
- **crew** — *persistent meatbag fast-path (long-lived, named).* `gagent spawn
  crew <name> --task "…"`. Mayor×polecat hybrid: writes code, runs an inline
  reviewer, files a ship bead with the PR URL at PR time on `agents/crew/*`. No
  bead needed to start; cannot merge to master, prod-deploy, spawn polecats, or
  amend accepted ADRs. Worktree persists across tasks.
- **decomposer** — *bead splitter (ephemeral, issues-only).* Mayor/deacon-
  dispatched. Reads a large parent bead, files N polecat-doable children with
  formal dependency edges, writes no code, never closes the parent before
  children exist on origin.

---

## 5. MUST/SHOULD inventory

Deduplicated by capability; every distinct decision is one line citing its
strongest source(s). Organized by subsystem for top-to-bottom review.

### 5.1 Deployment, config & forkability (ADR-0004)

- MUST treat all orchestration-layer deployment identity as configuration, never code — the fork test passes with zero code edits. (adr: 0004; bead: go-w84m)
- MUST run the same code unchanged across single-dir, multi-host, and k8s — config differs by which layer supplies values, never a code branch. (adr: 0004)
- MUST give every deployment-specific value exactly one owning config layer (no duplication; a value is a join key at most). (adr: 0004)
- MUST split ownership into tier-1 code (zero deployment identity), tier-2 deployment config (identity, N per fork), tier-3 per-target-repo policy (`<target-repo>/.gorkorch/`). (adr: 0004)
- MUST split tier-2 into portable config 2a (no machine paths), machine-local overlay 2b (`site.yaml`, never checked in, 1 per host), and injection channel 2c (env/ConfigMap/Secret). (adr: 0004)
- MUST keep machine paths out of every checked-in file. (adr: 0004; bead: go-vtex)
- MUST keep the portable layer-2 schema: `deployment.name`, `backends.{issues_url,forge,forge_base,forge_org}`, `repos[].{prefix,name,remote,default_branch}` (prefix unique), optional `control_plane.default_prefix`, `credentials.*` (refs only), `k8s.{namespace_pattern,image}`. (adr: 0004; code: deployment.py)
- MUST carry the whole portable YAML verbatim under one ConfigMap `data` key when materialized for k8s — never explode fields into separate keys. (adr: 0004)
- MUST resolve config in order: `GORKORCH_*` env/ConfigMap/Secret (2c) → `site.yaml` (2b) → portable layer-2 SoT (2a); env is the sole override channel. (adr: 0004; code: deployment.py)
- MUST locate config via `$GORKORCH_CONFIG` → `${XDG_CONFIG_HOME:-~/.config}/gorkorch/gorkorch.yaml`; the holding dir is the control-plane home that anchors spawns. (adr: 0004; doc: README.md)
- MUST keep the tier-2 control-plane home (dotless `…/gorkorch/`, 1 per deployment) distinct from the tier-3 per-repo policy dir (dotted `<target-repo>/.gorkorch/`, 1 per coordinated repo). (adr: 0004)
- MUST set `repos[].default_branch` per repo (no global `origin/dev` assumption; gorkorch's own base is `master`). (adr: 0004)
- MUST require schema=1, non-empty `repos[]` each with prefix/name/remote/default_branch, unique prefixes, and a `control_plane.default_prefix` matching a repo; require `site.yaml paths[name]` for every repo when site.yaml is present. (code: deployment.py:load_deployment_config)
- MUST hard-error at config load (before any spawn side effect) on duplicate prefix, missing field, an unmatched `site.yaml` path name, an unmatched default_prefix, or a non-git path. (adr: 0004; code: deployment.py)
- MUST fall back to legacy resolution (`--repo` defaults to cwd, branch `origin/dev`) only when no deployment config is installed. (code: deployment.py:_resolve_spawn_repo_legacy; doc: README.md)
- MUST ship a diff-scoped fork-test lint that fails CI when a new deployment-identity literal (abspath, forge host, known host, hardcoded prefix→repo) enters tier-1 code or a shipped role prompt. (adr: 0004)
- MUST keep the bead store as the existing N-prefixes:1-tracker SoT (prefix is a query namespace, not a store selector). (adr: 0004; bead: go-njdu)
- MUST support per-repo `.gorkorch/config` overriding runtime/model defaults per (role × consumer repo). (bead: go-4t2e, go-q1ux)
- SHOULD migrate to config in staged, no-flag-day polecat beads (loader → prefix→repo → backend/cred refs → host/policy → portable/machine split → k8s injection). (adr: 0004)
- SHOULD publish a repo-onboarding guide: how to add a repo to gorkorch and what it means for an existing checkout. (bead: go-y03k)

### 5.2 Spawn mechanics

- MUST spawn each agent as one git worktree + one tmux window + one runtime session in a single `gagent spawn <role> <slug>`. (code: spawn.py; doc: README.md)
- MUST land the worktree at `<target-repo>/.agents/<role>-<slug>/`, anchored next to the main `.git` even when invoked from inside a linked worktree. (code: paths.py, git.py:canonicalize_repo)
- MUST ensure `<target-repo>/.gitignore` ignores `.agents/` before creating the worktree (idempotent). (code: spawn.py, paths.py)
- MUST normalize the slug once, stripping a redundant leading `<role>-` so `polecat-polecat-*` worktrees never form. (code: paths.py:normalize_slug; bead: go-kkig)
- MUST validate the `--issue` bead via tracker show before side effects: not-found refuses (exit 5); closed bead warns but proceeds. (code: spawn.py, bead.py; bead: go-6rso)
- MUST refuse to spawn (exit 2) when the worktree dir exists without `--reuse-worktree`, or when a tmux window of that name exists. (code: spawn.py)
- MUST run the per-repo pre-spawn hook `<target-repo>/.gorkorch/pre-spawn.sh` (if present + executable) as the last gate before any target-repo side effect, aborting (exit 4) on non-zero exit; warn-but-proceed when present-but-not-executable. (code: prespawn.py; bead: go-6ce4)
- MUST give the pre-spawn hook `GORKORCH_ROLE/SLUG/REPO` (+ `GORKORCH_BEAD` when `--issue`), run it with cwd = target repo, and capture-but-never-inject its output into the first turn. (code: prespawn.py)
- MUST compose the system prompt and write it before handing a path to the runtime adapter. (code: spawn.py, prompt.py)
- MUST resolve the spawn model by precedence CLI > config role_runtime (runtime-matched) > runtimes.<rt>.model > role frontmatter > inherited parent-pane model, refusing (exit 2) an unknown model. (code: spawn.py, runtimes/__init__.py; bead: go-930u, go-q1ux)
- MUST keep `--model` optional: absent ⇒ no `--model` arg ⇒ inherit the runtime default; explicit `--model` always wins. (doc: model-utilization-topology.md; code: spawn.py)
- MUST merge env as role < runtime < agent-session so runtime safety/observability invariants cannot be shadowed by a role's `env` file. (code: spawn.py:_merged_env)
- MUST inject `GORKORCH_AGENT_SESSION=1` into every spawned pane so git hooks refuse writes on the shared main checkout. (code: prespawn.py)
- MUST propagate spawn runtime/model to nested `gagent spawn` calls via pane env. (code: prespawn.py)
- MUST auto-default the mayor's first-action (when omitted) to a turn naming the latest `role: mayor` handoff doc, with a defensive self-targeting check; other roles get no injection; explicit `--first-action` wins. (code: spawn.py, prompt.py:resolve_mayor_handoff_default; bead: go-9dqq, go-411g)
- MUST wire refinery forge creds into `<worktree>/secrets/gitbucket.env` (refinery role only) and set a `gb_auth` pane flag on success. (code: spawn.py, refinery_creds.py)
- MUST resolve the input-ready wait timeout by precedence CLI `--input-wait-timeout` > adapter default > 15s. (code: spawn.py; bead: go-cm4f)
- MUST best-effort remove a partially-created worktree when spawn aborts after worktree-add, and restore protected main checkouts on every exit path. (code: spawn.py, git.py)
- MUST append a durable spawn-audit JSONL event (e.g. on quota-probe failure) for fail-open RCA. (code: spawn.py)
- MUST support `--dry-run` that prints the full plan (worktree add, gitignore, tmux, env, model, first turn, prompt byte count) and touches nothing, skipping the quota probe. (code: spawn.py)
- SHOULD leave the operator's tmux view alone by default, jumping clients only on `--switch`. (code: spawn.py, tmux.py)
- SHOULD scope deacon/refinery scans by `--project`/`<prefix>` so a project's beads are not starved by a sibling default. (bead: go-njdu)

### 5.3 Prompt composition & role prompts

- MUST split role guidance into gorkorch-owned `roles/<role>/prompt[.<runtime>].md` (identity) and consumer-owned `<repo>/.gorkorch/role-guidelines/<role>.md` (affordances). (doc: role-prompt-composition.md; bead: go-b1us, go-bmmz)
- MUST compose one system prompt at spawn = base + meatbag-not-monkey block + fleet runtime overlay + append-only per-role delta + consumer guidelines; no other implicit content enters the system-prompt layer. (code: prompt.py:compose_role_system_prompt; adr: 0003; bead: go-5twf)
- MUST keep `roles/<role>/prompt.md` as the 1-per-role runtime-agnostic base. (adr: 0003)
- MUST author fleet runtime overlays at `roles/_shared/runtime/<runtime>.md` (1 per runtime). (adr: 0003)
- MUST keep `prompt.<runtime>.md` an append-only delta (0..1 per role×runtime), empty/absent unless genuinely role×runtime-specific; reject deltas duplicating base lifecycle. (adr: 0003; code: prompt.py)
- MUST strip YAML frontmatter from each composed part (frontmatter parsed separately for model/runtime). (code: prompt.py)
- MUST discover guidelines by convention at `<target_repo>/.gorkorch/role-guidelines/<role>.md`, not via config; refuse one whose `role:` frontmatter mismatches the spawn role. (doc: role-prompt-composition.md; code: prompt.py)
- MUST NOT compose `CLAUDE.md` into the system prompt — it stays a runtime read at lifecycle step 3. (doc: role-prompt-composition.md; adr: 0021)
- MUST NOT use a per-runtime full-mirror prompt ("I don't want 3 prompts per agent"); divergence is an append-only delta only. (adr: 0021, 0003)
- MUST validate a role as dispatchable under a non-claude-code runtime only when a fleet overlay or valid append-only delta exists. (code: prompt.py:assert_runtime_dispatchable; doc: cursor.md)
- MUST keep runbooks (`docs/*.md`) as the SoT for long procedural bodies; prompts/guidelines cite paths, never duplicate prose. (doc: role-prompt-composition.md)
- MUST keep role prompts under the tmux command-arg length limit (a 16928B prompt broke spawn via tmux "command too long"); deliver the prompt by file path, not argv. (bead: go-mj71; code: runtimes/claude_code.py)
- MUST compose the first user turn as: identity line, optional front-loaded first-action, optional `Review lens:` directive, assignment block (issue/task/no-assignment), then "read issue + CLAUDE.md, then run your lifecycle." (code: prompt.py:compose_first_turn)
- MUST keep reviewers and mayor/architect on premium models; fix frontmatter drift across variants so the merge gate never runs weaker than intended. (doc: model-comparison-2026-05.md; bead: go-lh1f, go-jjou, go-zq3l)
- MUST apply the existing-primitives + change-class lens fanout before ADR work in architect/mayor/reviewer prompts. (bead: go-z3zf, go-8wri; doc: lenses/)
- SHOULD lint role prompts: cap section length to 1–2 sentences + link, flag must-fire imperatives lacking a paired trigger, prefer descriptive over imperative where not truly must-fire. (bead: go-l2lm, go-6fe8, go-73sk)
- SHOULD wire a fleet-CLI cheatsheet (~30-line summary + path reference) into the polecat prompt. (bead: go-0cth, go-69uf)
- SHOULD codify quality + adversarial-review doctrine and "meatbag is not the agent's monkey" into role prompts. (bead: go-8lpy, go-xow0)
- SHOULD keep `roles/<role>/intent.md` as the runtime-neutral SoT when a role ships ≥2 runtime variants. (doc: runtime-evaluation.md, cursor.md)
- SHOULD gate issue creation on a declared requirement-chain via role prompts + filing guidance. (bead: go-cx1e)
- SHOULD land ADR-0040 role-prompt deltas (mayor fidelity-pass, architect no-close-on-PR-open, reviewer pass-presence check, `needs-meatbag` merge-gate honoring). (bead: go-rgt7)

### 5.4 Runtime adapters (claude-code / cursor / opencode)

- MUST expose a runtime-adapter registry name → module; adding `runtimes/<name>.py` + a registry entry is the entire extension mechanism. (code: runtimes/__init__.py; doc: cursor.md)
- MUST set runtime at spawn time, immutable for the session; 1 runtime per spawn; session identity is `<role>-<slug>` with runtime as metadata, not part of the window name. (doc: cursor.md, runtime-evaluation.md)
- MUST require a runtime to be TUI-in-tmux compatible (`gagent send` paste-inject + `tmux capture-pane`); forbid ACP / headless / WebSocket transports that route I/O off the pane. MCP servers consumed by a TUI runtime are allowed. (doc: runtime-evaluation.md, cursor.md)
- MUST require each adapter to implement build_command, pre_spawn, post_spawn, runtime_env, model validation, and the SUPPORTS_QUOTA_PROBE / SUPPORTS_SELF_CLEAN / INPUT_WAIT_TIMEOUT_S metadata. (code: runtimes/__init__.py)
- MUST resolve `(runtime, model, extras)` per role by precedence CLI > per-role config role_runtime > role_runtime.default > inherited parent-pane env > hardcoded fallback. (code: runtimes/__init__.py:resolve_role_spawn)
- MUST suppress an inherited parent-pane model when the spawn runtime is config- or CLI-pinned, and return a config role_runtime model only when its runtime matches the spawn runtime (so a cursor `model: auto` never leaks into a claude-code spawn). (code: runtimes/__init__.py)
- **claude-code:** MUST build argv `claude --dangerously-skip-permissions --disallowedTools AskUserQuestion --settings <fleet-settings> --name <role>-<slug> --append-system-prompt-file <path> <first_turn>` (+ `--model`). (code: runtimes/claude_code.py)
- claude-code: MUST disable `AskUserQuestion` so an unattended pane never stalls on a dialog. (code: runtimes/claude_code.py)
- claude-code: MUST load `fleet-claude-settings.json` via `--settings`, disabling the Playwright MCP plugin regardless of operator settings (OOM contributor). (code: runtimes/claude_code.py; doc: README.md; bead: go-u0qg)
- claude-code: MUST inject `CLAUDE_CODE_ENABLE_PROMPT_SUGGESTION=false` so cross-pane capture cannot misread ghost-text as a directive. (code: runtimes/claude_code.py; doc: README.md; bead: go-pvtp)
- claude-code: MUST pre-trust the worktree path in `~/.claude.json` (atomic read-modify-write, flipping only `hasTrustDialogAccepted`) before exec. (code: claude_trust.py)
- claude-code: MUST poll the pane post-spawn and auto-accept the bypass-permissions dialog within 15s, failing open with a WARN on timeout. (code: runtimes/claude_code.py)
- claude-code: MUST set SUPPORTS_QUOTA_PROBE=True and SUPPORTS_SELF_CLEAN=True. (code: runtimes/claude_code.py)
- **cursor:** MUST launch the bare `cursor-agent` TUI (never `-p`/headless; documented hangs), no positional first turn. (code: runtimes/cursor.py; doc: cursor.md; bead: go-xvep)
- cursor: MUST deliver the role prompt by writing `<worktree>/.cursor/rules/role.md` (`alwaysApply: true`); `AGENTS.md`/`CLAUDE.md` targets are rejected; copy (not symlink) so the worktree is self-describing. (code: runtimes/cursor.py; doc: cursor.md)
- cursor: MUST pre-trust the worktree by writing `~/.cursor/projects/<sanitized>/.workspace-trusted`. (code: runtimes/cursor.py; bead: go-tf95)
- cursor: MUST paste-inject the first turn after input-ready: literal text, settle, then a SEPARATE Enter (bracketed paste absorbs an inline Enter); poll input-ready up to 45s, extending while workspace-trust progresses. (code: runtimes/cursor.py; bead: go-epvu)
- cursor: MUST prepend gorkorch `bin/` to pane PATH so in-pane `gagent close` resolves despite cursor's own `agent` symlink. (code: runtimes/cursor.py; doc: README.md)
- cursor: MUST set SUPPORTS_QUOTA_PROBE=False (no `/usage` analog → fail-closed quota gate) and SUPPORTS_SELF_CLEAN=True. (code: runtimes/cursor.py; doc: cursor.md)
- **opencode:** MUST launch the `opencode --agent <role>` TUI (permissions in the agent file, no skip-permissions flag), writing `<worktree>/.opencode/agents/<role>.md` and an `opencode.json` with `permission.question: deny` + an `external_directory` allowlist. (code: runtimes/opencode.py; bead: go-torl, go-peub)
- opencode: MUST keep adapters free of hardcoded cluster identity (no hardcoded vLLM host). (code: runtimes/opencode.py; bead: go-vtex)
- MUST instruct cursor/opencode roles (via the fleet overlay) that the assignment arrives in the paste-injected first turn (wait for it before claiming) and that in-pane `gagent close` is the last act, only after reviewer SHIP/ESCALATE or explicit mayor exit. (code: roles/_shared/runtime/*)
- MUST rewrite (not literally copy) a per-runtime prompt against the target runtime's primitives, since Skill tool / `<system-reminder>` / settings hooks do not exist outside Claude Code. (doc: runtime-evaluation.md)
- SHOULD enable exactly one second runtime at a time (opencode recommended), gated on an 8/8 end-to-end smoke per role, polecat first. (doc: runtime-evaluation.md, cursor.md; bead: go-8rs8)

### 5.5 Worktree & git protection

- MUST add the worktree with `git worktree add --detach <resolved-sha>`, never retargeting the shared main HEAD; resolve the ref then verify the worktree HEAD matches, raising on drift. (code: git.py:worktree_add; bead: go-h72s)
- MUST default the worktree to detached HEAD at the integration tip; attach an explicit `--branch` inside the worktree only for non-reviewer writing roles. (code: spawn.py, git.py; bead: go-eqv4)
- MUST create a fresh `agents/polecat/<slug>` worktree when `--branch` is unset — never silently inherit the prior checkout's branch. (code: git.py; bead: go-eqv4, go-7jg4)
- MUST FF-check (or detach) every registry main checkout before reading role prompts, and ABORT the spawn (exit 3) when a checkout has diverging local work, rather than auto-discard it. (code: git.py:fleet_protected_main_checkouts_ff_check; bead: go-igud)
- MUST protect the main checkout from agent git-writes: install agent-main-guard hooks (`core.hooksPath`), record `gorkorch.protectedDefaultBranch`, and refuse writes when `GORKORCH_AGENT_SESSION=1`. (code: git.py:ensure_agent_main_guard_hooks; bead: go-h72s, go-3ftw)
- MUST detach a protected checkout to its base when behind-and-ancestor on a clean tree; raise divergent on uncommitted tracked changes or local commits not on base; self-heal the off-master and DIRTY cases. (code: git.py:protected_main_checkout_ff_check; bead: go-5n2d, go-eye8)
- MUST restore (detach) protected main checkouts to base on spawn teardown / `gagent close`, no-op when the tree isn't safely detachable. (code: git.py, cli.py)
- MUST treat a worktree as clean while ignoring spawn scaffolding (`.gorkorch/.spawn/`, `.cursor/`, `.opencode/`, worktree-local `state/`, `*.lock`) via one shared helper. (code: git.py, agent_watch.py:worktree_is_clean; bead: go-3ecr, go-3sc6)
- MUST detect untracked APP files in the dirty-guard (a data-loss near-miss reaped a polecat with unpushed work) while treating tool noise as ignorable. (bead: go-mpx0, go-ittk)
- MUST consider committed work pushed iff HEAD is reachable from some remote-tracking branch; treat no-commits as pushed and any git error as not-pushed (fail-safe). (code: git.py:head_is_on_a_remote)
- MUST treat `git fetch` during FF-check as advisory (timeout-bounded, swallow failures) so a flaky network never fails the spawn. (code: git.py)

### 5.6 tmux & inter-agent messaging

- MUST use one shared detached tmux session named `agents`, creating it lazily with a placeholder window reaped after the first real window. (code: tmux.py, paths.py:TMUX_SESSION)
- MUST create each window with `tmux new-window -d` at the worktree cwd, injecting role/runtime env via one `-e KEY=VALUE` per entry. (code: tmux.py:new_window)
- MUST reject a `tmux new-window` command string over 8192 bytes (`TMUX_COMMAND_MAX_BYTES`) with an actionable error. (code: tmux.py)
- MUST send a nudge as literal text (`send-keys -l`) followed by a SEPARATE Enter (bracketed paste absorbs an inline Enter). (code: tmux.py:send_keys)
- MUST classify a pane mid-turn runtime-aware (cursor spinner+Running+tokens; claude-code braille spinner + activity verbs), treating end-of-turn footers as idle, and detect cursor background-shell work so an idle prompt with work in flight isn't misclassified. (code: tmux.py; bead: go-vxns, go-urif, go-3sc6)
- MUST refuse `gagent send` mid-turn by default, overridable with `--force-mid-turn`, reporting a busy-detail snippet. (code: cli.py:cmd_send; bead: go-vxns)
- MUST resolve the calling pane's own window for self-close via `$TMUX_PANE`, returning None on any ambiguity so close refuses rather than killing the wrong window. (code: tmux.py:current_window_name)
- SHOULD document the missing Bash-tool-result exit-code workaround (infer failure from stdout heuristics). (bead: go-4i36)

### 5.7 Quota gate & usage probe

- MUST run a quota gate before spawn only for runtimes with SUPPORTS_QUOTA_PROBE (claude-code), refusing when the 5h-window remaining-% is below `--quota-min-pct` unless `--force-quota`. (code: spawn.py:_check_quota_gate)
- MUST default the threshold to 15%, disable when 0, and fail OPEN (warn, proceed, audit) when the probe itself errors. (code: spawn.py; bead: go-o19z)
- MUST fail CLOSED for cursor: passing `--quota-min-pct` under `--runtime=cursor` is a hard error without `--force-quota`; bare cursor warns "subscription is the budget envelope." (code: cli.py; doc: cursor.md)
- MUST probe `/usage` by spawning a throwaway claude tmux window, navigating past trust/permission dialogs, sending `/usage`, parsing the 5-hour-window and weekly sections into used/remaining %, and always killing the probe window. (code: usage.py; bead: go-o19z)
- MUST distinguish exit 2 (Claude rendered but format changed) from exit 3 (couldn't reach Claude). (code: usage.py)

### 5.8 Deacon — dispatch, pool, audit, state, notify

- MUST scope the deacon to "sync, not investigate" — dispatch ephemeral agents and keep their resources in sync; RCA is mayor/polecat. Resources = issues + VMs + worktrees + branches. (doc: deacon.md; bead: go-2059)
- MUST maintain a steady-state polecat pool of N (env `DEACON_POOL_TARGET`, default 6); the throughput floor is alive polecat count; pool-fill dispatches `min(target − alive, candidates)`, not reactive 1-in-1-out. (doc: deacon.md; code: deacon_actions.py, deacon_dispatch_audit.py; bead: go-e6zg, go-gk4b)
- MUST scan the ready queue on every watch tick (not once per cycle-restart) so the pool refills promptly. (bead: go-cgrd)
- MUST drive reviewer/architect dispatch as a queue-drain (one spawn per dispatchable standalone bead), capped at MAX_NONPOLECAT_DISPATCH_PER_CYCLE (6), restricted to roles {reviewer, architect}. (code: deacon_actions.py; bead: go-mxh0, go-fd3v)
- MUST treat a bead dispatchable only when status=open, ready, not blocked, role matches, no dispatch blocker, and lacking the merge-conflict label; order by ascending priority then created_at. (code: deacon_actions.py, deacon_dispatch_audit.py)
- MUST treat owner=mayor, deferred, persistent/decision-log, or in-pipeline as dispatch blockers. (code: deacon_actions.py, deacon_dispatch_audit.py)
- MUST treat a bead as in-pipeline only on a concrete signal (a pushed `agents/polecat/<id>*` or `agents/docs/<id>-*` branch, OR a live `polecat-<id>`/`reviewer-<id>` window) — NOT by the assignee field alone. (doc: deacon.md; code: deacon_dispatch_audit.py; bead: go-0fp1, go-fhw3)
- MUST find an assignee for every open/in-progress bead; zero unassigned ready+open at steady state is the floor with a surface-or-dispatch obligation. (doc: deacon.md; bead: go-0fp1)
- MUST surface beads that pass filters but cannot be dispatched this cycle to the live mayor (or a `deacon-blocked:` note) — never silently skip. (doc: deacon.md)
- MUST auto-categorize null-assignee beads via ordered sub-rules (refinery:/deacon: → deacon; epic → decomposer; deploy/bootstrap-critical/VM-spin → polecat; ADR/decompose → decomposer; reviewer-shape → reviewer), surfacing to mayor when no rule matches. (code: deacon_actions.py)
- MUST default-dispatch a ready, unblocked, non-owner=mayor bead unless a concrete blocker is named; ambiguity defaults to dispatch, routing a genuinely unscoped bead to the mayor. (doc: deacon.md; bead: go-vg02)
- MUST sweep `in_progress` beads with no live agent back to `open` (5-minute `started_at` grace; read notes first to skip deliberate holds). (doc: deacon.md; bead: go-0vc6)
- MUST classify dialog-stalled polecats and route: routine code-shape choice → nudge the polecat to decide from the repo; option-pick/architectural → mayor; genuine decision/authorization → meatbag — deciding the routing, never answering the code question. (doc: deacon.md; bead: go-blub)
- MUST respawn a refinery when ≥1 open `agents/polecat/` PR exists for a repo with no live refinery (stagnation threshold 1). (doc: deacon.md; bead: go-ax1k)
- MUST dispatch a rebase polecat (one per stuck bead, pool-capped) for ready+open beads labeled `refinery=merge-conflict` with a pushed branch and no live polecat window. (doc: deacon.md; code: deacon_actions.py; bead: go-iavu)
- MUST exempt control-plane roles (mayor/deacon) from the idle-reaper. (bead: go-i478)
- MUST default a `--placement.host=<host>` pin and a ≤6 concurrent VM-spinner subcap on VM-spinning dispatch (detected by `bootstrap-critical=true` or deploy/cloud-infra body patterns), honoring an explicit bead opt-out and logging the override. (doc: deacon.md; bead: go-jmqd)
- MUST resolve dispatch runtime by tier: default opencode/<model> when the local backend probe is healthy, fallback cursor/auto when unhealthy, critical-path claude-code/<model> for assignee=mayor or `needs-opus`; apply only to bulk-dispatch roles {polecat, reviewer, refinery}. (code: deacon_runtime_defaults.py; bead: go-voj9, go-ccit)
- MUST persist deacon state across compaction: a JSON state file (pool policy, dispatches, watchers) plus an append-only action log; recover from `gagent list`/`issues list`/notes/memory + state on each compress. (doc: deacon.md; code: deacon_state.py, deacon_current_log.py; bead: go-oas3, go-cxde)
- MUST run a stall self-check: when the unassigned floor > 0 and no `surface` action was logged within the window (default 60 min), report a stall (exit 1). (code: deacon_current_log.py)
- MUST notify the mayor (deduped, via `gagent send`) on merge-gate PRs, refinery reds/regressions, reviewer SHIP/REJECT verdicts, stuck-unmerged (closed >12h, still cherry-unpicked), `@mayor-<slug>` mentions, and close-without-PR. (doc: deacon.md; code: deacon_mayor_notify.py; bead: go-yg6b)
- MUST refuse to `gagent send` a mayor mid-turn, falling back to a bead note, applying the Enter chase after send. (doc: deacon.md; bead: go-urif)
- MUST treat the tmux window kill (not worktree cleanup) as what frees the CAP slot. (doc: deacon.md)
- MUST default to `--dry-run` (plan JSON), executing side effects only under `--apply`; dedupe close/categorize to one per bead; log every applied action. (code: deacon_actions.py)
- SHOULD run `deacon-dispatch-audit` every cycle and trend `unassigned_dispatchable` to 0; run an external watchdog as a belt-and-suspenders floor poller. (doc: deacon.md; code: deacon_dispatch_audit.py, bin/deacon-watchdog)
- SHOULD notify the mayor on dependency transitions (a bead newly unblocked) without time-based polling. (bead: go-oomz)
- SHOULD codify a deacon env-reap policy: reap bead-named envs/worktrees with no live polecat, excluding a long-lived allowlist. (bead: go-e1yo)
- SHOULD suppress redundant `surface_to_mayor` for architect-owner candidates the deacon can route directly. (bead: go-oj59)

### 5.9 Refinery — batch, validation, merge-gate

- MUST run the refinery as an ephemeral one-shot dispatched by the deacon per ready batch; on a clean APPROVE the mayor does zero work (refinery owns merges). (doc: refinery.md; bead: go-h3lm)
- MUST include in the Step-1 candidate set `in_progress` + SHIP-closed beads with pushed branches, paging the entire set and client-sorting by closed_at/updated_at (no server-side sort). (doc: refinery.md; bead: go-drkn, go-2h7d)
- MUST exclude `docs/**` branches from refinery auto-merge — docs go through mayor adversarial review. (doc: refinery.md; bead: go-882s)
- MUST match candidate branches prefix-agnostically (any remote branch carrying the bead id, minus integration base + housekeeping), not anchored on a fixed `origin/(polecat|fix|feat)/` regex. (doc: deacon.md, refinery.md; bead: go-fhw3)
- MUST abort the candidate scan entirely when the integration base is absent, and never let `git cherry` silently DELETE branches when the base ref is missing — capture cherry's exit code, never conflate a failed cherry with "zero `+` lines." (doc: refinery.md; bead: go-8rhl)
- MUST skip a branch whose diff against the base is empty (catches squash-merges ancestry/`git cherry` miss); delete a stale remote branch only when cherry succeeded with zero `+` lines. (doc: refinery.md)
- MUST detect a head_sha already on the base → skip + auto-close the stale PR with a greppable comment, then delete the remote branch. (doc: refinery.md; bead: go-dsdr)
- MUST dispatch one ephemeral reviewer per ready candidate at Step 1b (slug = bead id), treat the verdict as BLOCKING (hold REJECT/QUESTION out before Step 2), and treat a missing verdict after the 10-minute wait as NOT a hard block (logged; may proceed). (doc: refinery.md; adr: 0001, 0020; bead: go-bvxy)
- MUST reassign the candidate set to the filtered survivors before Step 2; Step 2 must not re-scan or re-discover candidates. (adr: 0001)
- MUST skip per-candidate merge conflicts (reopen with diagnosis + label `refinery=merge-conflict`) rather than fail the whole batch — the survivor batch ships; exit when all candidates conflicted. (doc: refinery.md; bead: go-5lbt, go-iavu)
- MUST resolve the integration base per-repo (prefer `origin/dev`, else the remote default; abort only when none resolves) and the validation profile per-repo (preferring `<repo>/.gorkorch/role-guidelines/refinery.md` overrides). (doc: refinery.md; bead: go-zlsg, go-488i)
- MUST give the refinery prompt the per-repo branch-model + validation step so a repo without `origin/dev`/`deploytest` does not stall on a clarifying question. (doc: refinery.md; bead: go-zlsg, go-5dlh)
- MUST keep exactly one refinery runbook as SoT — the live refinery executes `<repo-root>/docs/refinery.md`; a fix landing only in a sibling repo's runbook is a cardinality violation. (doc: refinery.md; bead: go-p7mk, go-n6fe)
- MUST re-check each approved candidate's `bootstrap-critical=true` LABEL at merge time (label authoritative, PR title informational; migrated from a title-substring to a label). (doc: refinery.md; bead: go-75lz, go-oefl)
- MUST run the prod-shape gate (Step 3c, in-place branch) after Step 3 green under the deploytest profile only; skip under make-test; a 3c skip is non-blocking (only `failed` blocks ship); do not reopen shipped beads on a 3c red (env-contract bug, not the candidates). (doc: refinery.md; bead: go-i1tg, go-40iy)
- MUST run the dual-substrate gate (Step 3b) for bootstrap-critical batches: spin a per-batch client-side ephemeral `integration-<ts>-client` pointed at the long-lived `deploytest` as read-only SoT, run the cold-start chain, tear the client env down unconditionally, and never delete `deploytest`. (doc: refinery.md; adr: 0021; bead: go-qpm3)
- MUST halt on a red Step 3b (no FF, no `dev-validated` advance, leave the integration branch open, file a regression bead, mail a mayor) — refinery reports, does not bisect. (doc: refinery.md)
- MUST FF-push the integration base to the integration tip on green ship, never `--force`; FF-push `dev-validated` (a branch) only under the deploytest profile. (doc: refinery.md)
- MUST bail a concurrent-push (non-FF) race with at most 1 retry (re-merge survivors, re-validate once, retry FF); a second non-FF files a regression bead and exits. (doc: refinery.md)
- MUST run Step-4b env-recreate retry (deploytest only, first red): destroy+recreate from the `dev-validated` tip, redeploy, re-attempt once; a second red is a confirmed regression → reopen shipped candidates as an informational suspect set, bisection deferred. (doc: refinery.md)
- MUST use the correct forge PR-close call (close, not "merge --method ff"), commenting the real merge SHA on direct-FF/bypassed PRs (FF-merges bypass the forge merge button); skip (never abort) the PR-close when no forge creds resolve. (doc: refinery.md; bead: go-oa9v, go-gruz)
- MUST resolve forge credentials in a fixed order (env ref → `secrets/gitbucket.env` → exported token); never hardcode one path; ban `/tmp` for refinery state (use worktree-local `state/`); symlink `secrets/` into the worktree before any deploy. (doc: refinery.md; bead: go-enhr)
- MUST sync `prompt.md` and a structural `prompt.opencode.md` in the same commit when editing a role prompt (byte-identity contract). (doc: refinery.md, polecat.md)
- SHOULD split generic refinery logic (in prompt) from repo-specific config (per-repo refinery guidelines/`.refinery.yml`); keep the prompt a ~6 KiB orchestration index with bodies in `docs/refinery.md`. (doc: refinery.md; bead: go-488i)
- SHOULD provide a refinery-replay harness (re-run a candidate refinery against a known-good batch, diff merge decisions, no merge) and a per-PR conflict-probe on bead-close. (bead: go-f2ag, go-ax7g)
- SHOULD post a `dev-validated`-advance digest (touched beads/ADRs/memories) to the decision-log feed on each advance. (bead: go-t6fp, go-uapy)

### 5.10 Reviewer & verdicts (ADR-0001 / 0020 / 0021)

- MUST gate every polecat-shipped PR on adversarial review at refinery Step 1b — every candidate, no label/path/size subset, no skips on `agents/polecat/*`. (adr: 0001; bead: go-bvxy)
- MUST define eligibility as the live Step-1 scan narrowed by an explicit allow-list of branch prefixes (`agents/{polecat,fix,feat}/*` reviewed; `docs/*` and `integration/*` not); a new `agents/<verb>/*` shape joins the list by amendment, never default-allow. (adr: 0001)
- MUST emit a single canonical `reviewer: SHIP|REJECT|QUESTION` line to bead notes as the verdict SoT (aliases APPROVE→SHIP, ESCALATE→QUESTION; latest-wins; one verdict per reviewer×candidate×PR-version). (doc: reviewer.md; code: reviewer_verdict.py; adr: 0020; bead: go-roub, go-bvxy)
- MUST treat reviewer verdicts as BLOCKING (supersedes any advisory framing): refinery holds REJECT or QUESTION out before Step 2; QUESTION has the same gravity as REJECT; reopen a held candidate with the hold note and retain its branch. (adr: 0020)
- MUST ship only on an AND of `reviewer: SHIP` AND green integration; mayor tie-break is allowed only for a disputed REJECT (false positive on scope/convention), never to override red-reviewer+green-integration or vice-versa. (adr: 0001)
- MUST provide an override path: `OVERRIDE: <reason>` bead note + mayor-merge with a matching merge message; no new override-verdict; the meatbag is the backstop. (adr: 0020)
- MUST keep the merge amendment forward-only — already-shipped REJECT PRs are not retro-blocked. (adr: 0020)
- MUST run the in-session fix loop (ADR-0021): a polecat classifies each RED as IMPL or STRUCTURAL, fixes IMPL in-session, and escalates STRUCTURAL via `gagent send mayor-<slug>`. (adr: 0021; bead: go-gjbv)
- MUST classify a fix as IMPL only when ALL hold: existing files only; no new entity/contract/schema/env-var/config-key/role/ADR/named-concept; no wire/API/persisted-data shape change; ≤ ~3 files OR ~50 LOC net; no cluster-graph re-run — else STRUCTURAL (default STRUCTURAL when unsure). (adr: 0021)
- MUST escalate to mayor as STRUCTURAL after 3 consecutive IMPL fixes that did not move the probe forward; bound the polecat→mayor wait at 10 min, then file a surface bead and exit. (adr: 0021)
- MUST have the mayor treat polecat pings as priority-interrupt work, answering concisely or replying "exit and file a bead" for >10-min ambiguity. (adr: 0021)
- MUST exit the polecat on `gagent close` after SHIP, mayor-directed exit, or a 4h hard cap. (adr: 0021)
- MUST have the reviewer enumerate ALL findings in one read pass, classify each BLOCKING vs ADVISORY, SHIP when zero BLOCKING, else drive the polecat to SHIP via `gagent send` and re-review; bound the reviewer at 15 min/cycle and a 60-min session cap, ESCALATE on cap. (adr: 0021)
- MUST provide a model-robust reviewer teardown via a spawn-watcher sentinel (`GORKORCH_REVIEWER_READY_FOR_CLOSE`), single-sourced for prompt + watcher, because weaker models narrate "agent close" instead of invoking it and leak windows. (doc: reviewer.md; code: sentinel.py; bead: go-ojgn, go-6487)
- MUST keep reviewers on premium models (never weaker than the gate); the merge gate must not run weaker than the work deserves. (doc: model-comparison-2026-05.md; bead: go-lh1f)
- MUST not authorize a polecat to merge its own PR (mayor merges after SHIP) or to dispatch other agents (only the `gagent send` channel to one named mayor). (adr: 0021)
- MUST scope the ADR-0021 charter to `--runtime=claude-code` until ADR-0003 composition lands at the code layer (other runtimes load their per-runtime files and run prior behavior). (adr: 0021)
- SHOULD emit `reviewer: QUESTION — split recommended` for 251–400 line diffs and REJECT >400 lines unless the bead body says `large-diff-authorized`. (adr: 0001)
- SHOULD add a static import lint as the durable fix for the import-missing class (review is a diff-reading gate, not static analysis). (adr: 0001)

### 5.11 Lenses (review concerns)

- MUST define a lens as one review concern codified as a rich artifact (principle, why, what to flag, examples, failure modes); a reviewer run loads exactly one lens as its entire goal. (doc: lenses/README.md)
- MUST store one active lens per file at `docs/lenses/<lens-id>.md` with frontmatter `id` = filename stem; retired lenses move to `archive/` with `status: archived`. (doc: lenses/README.md)
- MUST give every lens body the five `##` sections in order, each non-empty: Principle, Why it matters, What to flag, Good and bad examples, Failure modes. (doc: lenses/README.md)
- MUST treat `docs/lenses/change-classes.yaml` as the single SoT for lens selection (which lenses a change pulls); `INDEX.md` mirrors it; a lens never carries a second copy of its selection. (doc: lenses/README.md, change-classes.yaml)
- MUST compute the effective lens set as `always_on ∪ ⋃ change_classes[c].lenses` for every matched change-class. (doc: lenses/README.md)
- MUST map change-classes to lenses: `adr` (`docs/adr/**`) → sot-identification + atomicity + schema-consistency + framing-critique; `schema-api` → sot-identification + atomicity + schema-consistency; `component-code` (`agent_spawn/**`,`roles/**`,`bin/**`,`tests/**`) → sot-identification + atomicity; `infra-ops` (`scripts/**`,`Makefile`) → none; `docs` → sot-identification + schema-consistency + framing-critique. (doc: lenses/change-classes.yaml)
- MUST post a lens verdict (`pass | concerns | block`) with per-finding `file:line — what — why — severity`; lens verdicts are advisory and the mayor adjudicates at the merge gate. (doc: lenses/README.md)
- MUST hand a reviewer invocation exactly one `lens-id` (the `--lens` directive). (doc: lenses/README.md; code: prompt.py)
- MUST (sot-identification lens) classify each datum's SoT posture, flag a mirror treated as SoT (a grep/parser reading notes/close_reason/title as authoritative for git/PR/verdict state), and never persist server-derived fields (`ready`/`blocked`). (doc: lenses/sot-identification.md)
- MUST (atomicity lens) classify write semantics (REPLACE/append/set-add/CAS) per writable field, flag append-assumed-on-REPLACE and read-modify-write-without-CAS, and block when fleet safety gates on a REPLACE field with ≥2 concurrent writers and no mitigation. (doc: lenses/atomicity.md)
- MUST (schema-consistency lens) pin a canonical column schema for any ≥2-section catalog (`name | who reads | who writes | source of truth | cardinality | mirror locations`) and block on incompatible shapes for the same datum without reconciliation. (doc: lenses/schema-consistency.md)
- MUST (framing-critique lens) test the existence-implies-value assumption and block when a design's scope is driven by existence-equals-value framing with no live-consumer filtering. (doc: lenses/framing-critique.md)
- SHOULD apply the data-model lens quartet to research-catalog / data-model artifacts even on ambiguous path classification, via a `review-lens:<id>` label or mayor dispatch. (doc: lenses/INDEX.md; bead: go-8dev)
- SHOULD make lens-fanout spawn safe for N>1 reviewers via a detached ref / auto-detach, not a branch-exclusive `--branch` worktree that collides. (bead: go-pupc)

### 5.12 agent-watch (idle-reaper / death-respawn)

- MUST block-poll `gagent list` every interval (default 30s), exit 0 printing the window name when a watched agent disappears; lock the watched set to those alive at startup; exit 2 if none. (code: bin/agent-watch)
- MUST evaluate only reap-eligible ephemeral roles {polecat, reviewer, refinery, crew}; never streak-count or reap long-lived control-plane roles. (code: agent_watch.py)
- MUST require 3 consecutive idle polls (idle = idle prompt visible, not mid-turn / background-busy) before sweep-guard, vetoing (reset) when pane content changed or the pane PID has active children (liveness proof). (code: agent_watch.py; bead: go-uwmi, go-75dz)
- MUST run a 3-way sweep-guard before reaping: SURFACE if worktree dirty; REAP only when clean AND bead closed AND branch pushed; else SURFACE to mayor. (code: agent_watch.py; bead: go-mpx0)
- MUST immediately reap a reviewer pane showing the close sentinel when clean and a verdict is posted (no branch-push requirement, read-only role); else SURFACE. (code: agent_watch.py, sentinel.py; doc: reviewer.md; bead: go-ojgn)
- MUST append every REAP/SURFACE decision to a durable JSONL audit log with a liveness-proof tag. (code: agent_watch.py)
- MUST decouple polecat `gagent close` teardown from bead-close — fire on PR-pushed, stay alive for reviewer iteration. (bead: go-j8df; adr: 0021)
- MUST (death-respawn, `--respawn`) classify an unexpected death as SKIP / EXIT (bead closed) / RECOVER (bead open + worktree exists), and respawn a recoverable agent via `gagent spawn … --reuse-worktree`, inferring runtime from worktree scaffolding. (code: agent_watch.py; bead: go-spoa)
- MUST only respawn when fleet containment is active (systemd fleet.slice / explicit override), else SURFACE. (code: agent_watch.py; bead: go-od5g)
- MUST detect a mass-death signature (≥2 simultaneous deaths) and apply a global respawn backoff (per-window exponential, base 30s cap 600s, doubled under mass-death) to avoid storming an OOM host. (code: agent_watch.py)
- MUST contain fleet memory: run each agent under a systemd `fleet.slice` (MemoryMax/MemoryHigh) and protect session-critical procs via oom_score_adj — never launch directly into tmux with zero memory wiring. (bead: go-od5g)
- MUST flag live `polecat-*` windows stalled on an unanswered S#/Q# dialog (deduped by tail hash). (code: bin/deacon-dialog-stall-scan; bead: go-blub)

### 5.13 Polecat process contract

- MUST claim a bead via `issues update <id> --status=in_progress`, never by mutating `assignee` (assignee is a role-category). (doc: polecat.md; bead: go-ojo3)
- MUST write the test first, watch it fail, then implement (skip only when genuinely untestable); a bead is done when validated, not when code exists. (doc: polecat.md; CLAUDE.md)
- MUST stay inside the worktree (`.agents/<role>-<slug>`); read shared state, never write above the worktree. (doc: polecat.md)
- MUST survey for an existing handler before building a "missing" mechanism (existing-primitives lens), and sibling-read 1–2 files before editing. (doc: polecat.md; bead: go-zy20, go-qpga)
- MUST root-cause over surface-fix; an undocumented manual fix that belongs in code/config/schema goes there. (CLAUDE.md; doc: polecat.md)
- MUST self-review the diff before push (prod identity in dev paths, un-vended hostnames, bumped timeouts, committed secrets, cardinality-naming mismatches). (doc: polecat.md)
- MUST put ADR/design-docs-only changes on a `docs/<bead-id>` branch (not `agents/polecat/`) so they hit the mayor merge-gate and bypass refinery auto-merge; else use `agents/polecat/<bead-id>` (bead-id only, no suffix). (doc: polecat.md; bead: go-fnkb, go-t3au)
- MUST push before bead-close; the `close_reason` MUST carry `PR: <url>` or `no-PR: <reason>` (closing branch-only strands the fix). (doc: polecat.md; bead: go-crqx, go-6ndh)
- MUST spawn and supervise its own reviewer to a verdict (never assume the mayor/deacon dispatches it), applying fixes on BLOCKING findings on the same branch + PR, looping until SHIP or ESCALATE. (doc: polecat.md; adr: 0021)
- MUST formalize every prose dependency reference as a real `issues dep` edge (`ready`/`blocked` derive from edges). (doc: polecat.md; bead: go-1otl)
- MUST record each implementation decision in bead notes as made (Decision / Why / Alternatives / Tradeoff / Follow-up). (doc: polecat.md; bead: go-aelm)
- MUST STOP-and-surface to the mayor on a new SoT/config/cache path not meatbag-approved, and immediately on any env-contract gap (no silent workaround). (doc: polecat.md)
- MUST verify VM placement after `cloud infra create` (reject + teardown a forbidden host). (doc: polecat.md; code: scripts/verify-placement.sh; bead: go-f607)
- SHOULD pull logs on any verification failure and paste them under a `## Verification failure` heading before surfacing. (doc: polecat.md)
- SHOULD never punt to the meatbag work the agent can do itself; ask the meatbag only for decisions/authorization it cannot infer. (CLAUDE.md; doc: _shared/meatbag-not-monkey.md)

### 5.14 Schema / issues / close-reason

- MUST define `assignee` = a role-CATEGORY from the closed set {polecat, mayor, decomposer, reviewer, refinery, deacon} — the category that should work the bead, not a worker/window process name. (bead: go-srkk, go-okgc)
- MUST treat the canonical close_reason as exactly `PR: <forge-url>/…` and lint closed beads for legacy/non-canonical values; a closed bead with a pushed branch and neither `PR:` nor `no-PR:` is a stranded-fix defect. (code: close_reason_pr.py; bead: go-6ndh, go-crqx)
- MUST keep `ready`/`blocked` server-derived from `status` + `blocks` edges (never persisted). (doc: lenses/sot-identification.md)
- MUST place `<repo-root>/.issues/config` with the project `prefix` so tracker calls auto-target the right project. (bead: go-eiyr, go-fl18)
- MUST treat `notes`/`description`/`title` as REPLACE-semantics fields shared by concurrent writers (e.g. multi-lens reviewers): read-merge-append, never write-only-my-block. (doc: lenses/atomicity.md)
- SHOULD model epics as a convention (umbrella bead + `epic=<name>` label + dep edges), not a first-class issue type. (doc: gorkorch-vs-gascity.md)
- SHOULD fix highest-leverage prose-as-control-plane misuse (control flow encoded in prose instead of schema/labels/edges). (bead: go-g2mj, go-3ol1)
- SHOULD backfill `pr=` labels on closed beads by deriving the PR reference from each legacy `close_reason`. (bead: go-o4yb)

### 5.15 Panels & multi-model eval

- MUST load named panel compositions from `panels.yaml`; each panel has a non-empty `members` list, a `role` (default architect), unique member slots, and each member a `slot` + a registered `runtime` + optional `model`. (code: panels.py)
- MUST spawn every panel member as the panel role with the member runtime/model, deriving each slug as `{slug-prefix}-{slot}`, applying `--switch` only to the last member, aborting remaining members on the first non-zero exit. (code: panels.py)
- MUST aggregate multi-runtime reviewer verdicts via the canonical latest-wins parser: `reject_present` (exit 1) when any REJECT; unanimous mode ships only when all SHIP; majority mode ships at ≥ majority SHIP with zero REJECT; else inconclusive (exit 2). (code: panel_review/aggregate.py)
- MUST store multi-model panel eval runs under a per-run dir keyed `<YYYY-MM-DD>-<short-tag>`, each with README + `manifest.json` (machine SoT, `files_read_sha256`, explicit meatbag-approval fields) + inputs + per-reviewer dirs + comparison. (adr: 0002)
- MUST require non-null meatbag-approval fields for a live (non-dry-run) panel dispatch, and run a free-models smoke before any premium-model panel. (adr: 0002)
- MUST require a `## Files to read` section (repo-relative paths) in any high-value ADR/design that is a multi-model review candidate; refuse to dispatch when missing. (adr: 0002)
- MUST use tiered token capture (mandatory wall-clock; input/output tokens when the runtime exposes them; never use the CC-Max usage-window percent as a token count). (adr: 0002)
- SHOULD support a multi-reviewer panel for cross-cutting/structural PRs, gated on premium models by the meatbag (ADR-0001 amendment). (bead: go-l6ik)
- SHOULD provide a lens-proposal comparison panel and a failure-example miner (scan closed issues for past failures matching each candidate lens). (bead: go-a86j, go-e6ba)
- SHOULD route the verdict pipeline through PR comments as the SoT (reviewer/refinery/mayor emit to PR comments; parsers read back from them). (bead: go-18tx, go-mj20)

### 5.16 Models & utilization topology

- MUST clear reliable tool-use as the floor for any polecat/refinery/deacon model (malformed tool calls break the role regardless of intelligence); measure a local model's tool-call rejection rate before any local-polecat quality claim. (doc: model-comparison-2026-05.md)
- MUST never route refinery or mayor below the premium tier — a bad cycle costs more than the saved tokens. (doc: model-comparison-2026-05.md)
- MUST route a spawn to paid-and-idle subscription quota first, to local only when subscriptions saturate or quality requires it. (doc: model-comparison-2026-05.md)
- MUST land the spawn-contract change (`--model <alias>` passthrough + per-role default lookup) before any model-swap experiment; store a per-role model default as a single-line `roles/<role>/model.default`, not a global models file ("directory is the role"); keep the runtime axis orthogonal via `roles/<role>/runtime.default`. (doc: model-utilization-topology.md)
- SHOULD sequence model-swap experiments by impact × reversibility (cheapest/most-reversible role-model swap first; highest-judgment roles last), keeping refinery/architect/mayor on the premium tier until a re-enable trigger fires. (doc: model-utilization-topology.md)
- SHOULD reassess subscription utilization monthly and shift polecats toward local when premium weekly utilization exceeds ~80%; rerun the measurement protocol quarterly / on a model bump / on a quota change. (doc: model-comparison-2026-05.md)

### 5.17 Open / in-flight requirements (not yet landed)

- MUST extract mechanical dispatch rules out of role prompts into a single executable deacon action engine (in progress). (bead: go-4e6l)
- MUST run a role-prompt size lint on the mayor-merge path so a `prompt.md` cannot breach the byte budget unchecked. (bead: go-su99)
- MUST keep a cursor-auto polecat alive across a PR-push event so the tool-loop does not terminate despite the "stay alive" prompt content. (bead: go-a36l)
- MUST relocate the forge PR-CRUD scripts into gorkorch as fleet-owned tooling. (bead: go-koml)
- MUST codify the reviewer-wait mechanism in the polecat prompt's reviewer-iteration section, grep-detectable and within budget. (bead: go-ryc7)
- SHOULD design an ADR-proposal review panel managing role-based + repo-specific context, with cardinality, scaling, and conflict-resolution across multi-repo dispatch. (bead: go-3hxq)
- SHOULD load repo-wide guidance (CLAUDE.md/AGENTS.md) into the composed prompt for multi-repo role spawns, with a declared touched-repo set, conflict-resolution policy, and budget story. (bead: go-3hxq)
- SHOULD provide a gorkorch formula abstraction (multi-step workflow templates with deps + variables) with a chosen storage backend (config-repo + secret-store paths). (bead: go-on8b, go-w84m)
- SHOULD sweep forge cruft (deletable branches, duplicate/stale PRs) behind a safety check. (bead: go-04gk)

---

## 6. Source index

**ADRs (as found on disk; the 0003 number collides across two files):**

| ADR | Decision |
|---|---|
| 0001 | Polecat-PR reviewer merge-gate at refinery Step 1b (mandatory, hard-block, AND-gated with integration). |
| 0002 | Multi-model review eval harness: per-run dir layout, `manifest.json` SoT, token capture, meatbag-approval gate. |
| 0003 (consolidate-role-prompts) | Single base per role + append-only runtime overlays/deltas; spawn-time composition; overlay lint. |
| 0003 (crew-role) | Persistent named meatbag-fast-path role with inline reviewer; long-lived worktree; ship-bead at PR time. |
| 0004 | Orchestration code/config separation; three config tiers; fork test; fail-closed resolution. |
| 0020 | Blocking reviewer verdicts amendment (REJECT/QUESTION hold out; override path; forward-only). |
| 0021 | In-session fix loop (IMPL vs STRUCTURAL) + progress-based reviewer iteration; claude-code-scoped. |

> **Flagged gap (for meatbag):** ADRs 0005–0019 are referenced across docs but
> absent from `docs/adr/`; only 0001, 0002, two collided 0003s, 0004, 0020, 0021
> exist on disk. ADRs 0025/0027/0028/0040 are cited in beads/prompts as
> direction but not present as files in the source tree. The reimplementation
> should treat cited-but-absent ADRs as direction, not frozen invariants, and
> re-number to a single contiguous sequence.

**Docs:** README.md; Makefile; `docs/{polecat,reviewer,crew,decomposer,deacon,refinery}.md`;
`docs/role-prompt-composition.md`; `docs/runtime-evaluation.md`;
`docs/gorkorch-vs-gascity.md`; `docs/model-comparison-2026-05.md`;
`docs/model-utilization-topology.md`; `docs/runtimes/cursor.md`;
`docs/lenses/{README,INDEX,change-classes.yaml,atomicity,framing-critique,schema-consistency,sot-identification}`.

**Code (behavioral SoT):** `agent_spawn/{spawn,prompt,cli,git,tmux,usage,deployment,paths,prespawn,bead,sentinel}.py`;
`agent_spawn/runtimes/{__init__,claude_code,cursor,opencode}.py`;
`agent_spawn/deacon_{actions,dispatch_audit,runtime_defaults,state,current_log,mayor_notify}.py`;
`agent_spawn/{agent_watch,reviewer_verdict,close_reason_pr,panels}.py`;
`agent_spawn/panel_review/aggregate.py`; `bin/*`; `scripts/*`.

**Key beads (capability anchors):** go-8ox5 (CLI rename), go-w84m/go-srkk (config + assignee schema),
go-b1us/go-bmmz (prompt composition split), go-h72s (detached-HEAD protection),
go-bvxy/go-roub/go-ojgn (reviewer gate + verdict + teardown), go-qpm3 (dual-substrate gate),
go-0fp1/go-e6zg (deacon floor + pool), go-spoa/go-od5g (respawn + containment),
go-xvep/go-torl (cursor + opencode runtimes), go-pvtp/go-u0qg (capture-pane + OOM invariants).

---

## 7. Cardinality summary (entities × dimensions)

| Entity | Cardinality | Owner / SoT |
|---|---|---|
| Role | fixed taxonomy, 1 dir per role under `roles/` | gorkorch (city) |
| Role prompt | 1 base per role + 0..1 delta per (role × runtime) | gorkorch (city) |
| Runtime overlay | 1 per runtime, `roles/_shared/runtime/<rt>.md` | gorkorch (city) |
| Role guidelines | 0..1 per (consumer-repo × role), `<repo>/.gorkorch/role-guidelines/<role>.md` | consumer repo (rig) |
| Runtime adapter | 1 module per runtime under `agent_spawn/runtimes/` | gorkorch |
| Agent session | 1 tmux window + 1 worktree per spawn; identity `<role>-<slug>` | tmux session `agents` |
| Deployment config (layer-2 portable) | 1 per deployment/fork | config git repo |
| Machine overlay (`site.yaml`) | 1 per host, never checked in | host |
| Repo registry entry | N repos per deployment, unique `prefix` | layer-2 config |
| Bead / issue | 1 per worker session; N per repo (prefix namespace) | shared tracker |
| Reviewer verdict | 1 canonical line per (reviewer × candidate × PR-version), latest-wins | bead notes |
| Polecat pool | N live windows (default 6) | deacon state |
| Lens | 1 active file per lens-id; selection in `change-classes.yaml` | `docs/lenses/` |

---

*End of SPEC. Single file, no implementation. Awaiting meatbag review.*
