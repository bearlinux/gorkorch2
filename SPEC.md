# gorkorch2 — Clean-Room SPEC

> **Purpose.** This is a single-file, implementation-free specification of
> gorkorch2: a daemon-free cli for spawning and coordinating LLM coding-agent
> sessions in git worktrees + tmux. It is written so a fresh implementation
> can be built *from this file alone*, 
> It captures (1) the CLI command surface, (2) how the system prompt is
> composed ("city + rig"), (3) the role taxonomy, and (4) a reviewable
> top-to-bottom MUST/SHOULD inventory of every normative decision
>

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

### 0.2 MUST vs SHOULD

- **MUST** — a load-bearing invariant the reimplementation cannot violate
  without breaking a contract, a safety property, or fleet coordination.
- **SHOULD** — a strong convention/heuristic/recommendation; deviations are
  allowed with cause but the default is to follow it.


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
- **Orchestration code carries zero deployment identity.** All site-specific
  values live in configuration; the "fork test" (run unchanged on a new
  deployment with config-only edits) must pass. 
- **Work is tracked as issues (beads)** in a shared external tracker; one
  bead per worker session; relationships via dependency edges.

### 1.1 Example roles.

**polecat** solves one issue end to end.
**reviewer** spawned to help ensure adherence to requirements,provides a SHIP/REJECT/QUESTION verdict. 
**refinery** batches reviewer-approved, integration-green candidates and fast-forwards the integration base. 
**deacon** coordinates execution by spawning agents and coordinating dependencies and capacity.
**mayor** human interface and top level coordinator who prioritized human intent.
**architect** planning agent that plans technical direction on critical decisions before work dispatch.
**crew** is a persistent agent for human interaction for focused meatbag director work that is not distracted by high level coordination activities.
**decomposer** splits oversized beads into children. 

### 1.2 spawn mechanism
A spawn creates `<target-repo>/.agents/<role>-<slug>/` (a detached-HEAD
worktree) + a tmux window in the shared `agents` session + a runtime process
(Claude Code / cursor / opencode) whose **system prompt is composed at spawn
time** and whose **first user turn** points at the assigned bead. 

---

## 2. CLI contract

The CLI example name is  **`gagent2`**  
the name must not overlap with standard tooling for example `agent` would duplicate cursors name.

```
gagent2 [-h] {spawn,send,list,kill,close,usage,watch,setup} ...
  Spawn + manage Claude agent sessions in git worktrees + tmux.
```

### 2.1 `gagent2 spawn <role> <slug>`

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
aborted; `5` worktree-checkout drift or bead-not-found. 

### 2.2 `gagent2 send <session> <text>`

Deliver a prompt to a running session via tmux paste-inject.

```
positional: session (e.g. polecat-<prefix>-XXXX), text
options: --force-mid-turn   Send even if the pane shows Running (best-effort).
```

Refuses by default when the pane is mid-turn; runtime-aware liveness detection.

### 2.3 `gagent2 list [--output {table,json}]`

List live agent windows in the `agents` session (index/name/cwd/pid).

### 2.4 `gagent2 kill [session] [--repo R] [--force] [--all-stopped]`

Tear down a window and remove its worktree (`--force` for dirty;
`--all-stopped` reaps windows whose runtime process exited).

### 2.5 `gagent2 close [session]`

Close a window. No arg → self-close from the calling pane; with arg → close
that window (idle-reaper / deacon use). Refuses ambiguous targets. Removes the
worktree **before** killing the pane. Ephemeral roles' worktrees are removed;
long-lived roles (`mayor`, `deacon`, `crew`) keep theirs. 

### 2.6 `gagent2 usage [--timeout S]`

Probe Claude `/usage` in a throwaway tmux window; emit single-line JSON of
5-hour-window + weekly remaining percentages. Exit `0` parsed / `2` format
changed / `3` couldn't reach Claude. Used as the pre-spawn quota gate.

### 2.7 `gagent2 watch [--interval S] [--idle-threshold K] [--reap] [--respawn] <window>...` 

Block-poll `gagent2 list`; 
exit 0 when a watched agent disappears. 
should have a config and reasonable defaults for store patterns that indicate an agent window is idle waiting for user input. 

### 2.8 `gagent2 setup [--runtime r] [--model m] [--city] [--rig] [...] ` 

Should check that executable is in path.
Should deploy example/over-ride configs in city(create dir if needed), 
optionally register city into XDG config
optionally register rig into city config
set up example agent prompts if requested
set up set up repo mirror for worktrees to branch off of.


---

## 3. Prompt composition ("city" + "rig")

### 3.1 City / rig mapping

**city** and **rig** come from the Gas City vocabulary
**City** is the top-level orchestration config.
**Rig** is a scoped per-repo sub-project. 
gorkorch has no first-class multi-host rig today (doc: README.md "What's NOT here"), but
the **prompt-composition layering is exactly this split**:

- **City layer = fleet-owned, shared across every consumer repo.** 
  Contains configuration for
  - what agent roles exist
  - is a given agent ephemeral
  - what prompts should always be used for a role. 
  - for non-ephemeral agents should they be spawned at startup
  - what persistent named agents should exist.
  - prompt composition order and selection: example user agents.md, city agents.md, role agents.md, repo agents.md
 
- **Rig layer = consumer-repo-specific **
  repo specific config: its paths, forge, workflows/formulas, roles, specific prompt additions.


### 3.3 Example prompt delivery

- **claude-code:** written to `<worktree>/.gorkorch/.spawn/system-prompt.md`,
  passed as `--append-system-prompt-file`. (code: prompt.py, runtimes/claude_code.py)
- **cursor:** written to `<worktree>/.cursor/rules/role.md` with
  `alwaysApply: true`. (code: runtimes/cursor.py)
- **opencode:** written to `<worktree>/.opencode/agents/<role>.md` with agent
  frontmatter. (code: runtimes/opencode.py)

The runtime adapter never independently fetches guidelines — spawn passes the
composed result. 

## 4. MUST/SHOULD inventory

- MUST treat all orchestration-layer deployment identity as configuration, never code 
- MUST spawn each agent as one git worktree + one tmux window + one runtime session in a single `gagent2 spawn <role> <slug>`.
- MUST normalize the slug once, stripping a redundant leading `<role>-` so `polecat-polecat-*` worktrees never form.
- MUST refuse to spawn (exit 2) when the worktree dir exists without `--reuse-worktree`, or when a tmux window of that name exists.
- SHOULD support pre-spawn hook 
- MUST compose the system prompt and write it before handing a path to the runtime adapter. 
- MUST resolve the spawn model by precedence cli > config
- MUST allow env cli and config overrides, config overrides should follow a precedence order prefering more specfic over less
- SHOULD best-effort remove a partially-created worktree when spawn aborts after worktree-add
- MUST support `--dry-run` that prints the full plan (example: worktree add, tmux, env,runtime,  model, first turn, prompt composition) and touches nothing
- SHOULD leave the operator's tmux view alone by default, jumping clients only on `--switch`. 
- MUST keep arguments (example: role prompts) under the tmux command-arg length limit (example: a 16KB prompt could break spawn via tmux "command too long"); deliver the prompt by file path, not argv.
- SHOULD allow runtimes to be added through config only(examples: opencode,claude,cursor)
- MUST require a runtime to be TUI-in-tmux compatible (`gagent2 send` paste-inject + `tmux capture-pane`); forbid ACP / headless / WebSocket transports that route I/O off the pane. MCP servers consumed by a TUI runtime are allowed. 
- SHOULD set claude code example build argv `claude --dangerously-skip-permissions --disallowedTools AskUserQuestion --settings <fleet-settings> --name <role>-<slug> --append-system-prompt-file <path> <first_turn>` (+ `--model`). 
- claude-code: MUST disable `AskUserQuestion` so an unattended pane never stalls on a dialog. 
- claude-code: SHOULD recommend args in examples/config to disable unneeded MCP plugins(example:playwright) that could cause cause unneeded memory pressure.
- claude-code: SHOULD inject `CLAUDE_CODE_ENABLE_PROMPT_SUGGESTION=false` so cross-pane capture cannot misread ghost-text as a directive. 
- claude-code: SHOULD pre-trust the worktree path in `~/.claude.json` (atomic read-modify-write, flipping only `hasTrustDialogAccepted`) before exec. 
- claude-code: SHOULD poll the pane post-spawn and auto-accept the bypass-permissions dialog within 15s, failing open with a WARN on timeout. 
- cursor: SHOULD launch the bare `cursor-agent` TUI (never `-p`/headless),
- cursor: SHOULD pre-trust the worktree by writing (example: writing ~/.cursor/projects/<sanitized>/.workspace-trusted)
- cursor: SHOULD paste-inject the first turn after input-ready: literal text, settle, then a SEPARATE Enter (bracketed paste absorbs an inline Enter); poll input-ready up to 45s, extending while workspace-trust progresses.
- opencode: SHOULD launch with appropriate settings/config (example:the `opencode --agent <role>` TUI (permissions in the agent file, no skip-permissions flag), writing `<worktree>/.opencode/agents/<role>.md` and an opencode.json with permission.question: deny + an external_directory allowlist. )
- opencode: SHOULD keep adapters free of hardcoded cluster identity (no hardcoded vLLM host). 
- SHOULD include example prompts/first turn that instruct roles to gagent2 close as the last act
- SHOULD add the worktree with `git worktree add --detach <resolved-sha>`, never retargeting the shared main HEAD; resolve the ref then verify the worktree HEAD matches, raising on drift. 
- SHOULD default the worktree to detached HEAD at the integration tip;
- SHOULD FF-check mirror before worktree create
- SHOULD protect the main checkout from agent git-writes

- SHOULD use one shared detached tmux session named based on city creating it lazily with a placeholder window 
- SHOULD have optional config to reap default first window once a real agent starts.
- SHOULD create each window with `tmux new-window -d` at the worktree cwd, injecting role/runtime env via one `-e KEY=VALUE` per entry. 
- SHOULD reject a `tmux new-window` command string over 8192 bytes (`TMUX_COMMAND_MAX_BYTES`) with an actionable error. 
- SHOULD send a nudge as literal text (`send-keys -l`) followed by a SEPARATE Enter (bracketed paste absorbs an inline Enter). 
- SHOULD classify a pane mid-turn runtime-aware (cursor spinner+Running+tokens; claude-code braille spinner + activity verbs), treating end-of-turn footers as idle, and detect cursor background-shell work so an idle prompt with work in flight isn't misclassified.
- SHOULD refuse `gagent2 send` mid-turn by default, overridable with `--force-mid-turn`, reporting a busy-detail snippet. 
- SHOULD resolve the calling pane's own window for self-close via `$TMUX_PANE`, returning None on any ambiguity so close refuses rather than killing the wrong window. 
- MUST provide clear error reporting and exit codes.
- SHOULD support memory cap if available via cgroup to be enabled/configured
- SHOULD avoid frontmatter in prompts, only put models/settings in config files.

