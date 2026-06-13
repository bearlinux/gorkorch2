# gorkorch2 — Clean-Room SPEC

> **Purpose.** This is a single-file, implementation-free specification of
> gorkorch2: a daemon-free cli for spawning and coordinating LLM coding-agent
> sessions in git worktrees + tmux. It is written so a fresh implementation
> can be built *from this file alone*.
> It captures (1) the CLI command surface, (2) how the system prompt is
> composed ("city + rig"), (3) an example role set, and (4) a reviewable
> top-to-bottom MUST/SHOULD inventory of every normative decision.
>

---

## 0. Reading guide & conventions

### 0.1 Placeholders (forkable from birth)

This spec carries **no deployment-specific identity**. Every site value is a
placeholder the fork supplies from its own config:

| Placeholder | Meaning |
|---|---|
| `<cli>` | the CLI executable name the fork chooses |
| `<repo-root>` | absolute path of a checked-out repo on this host |
| `<target-repo>` | the consumer repo an agent works against (its main checkout) |
| `<city>` | name of the top-level orchestration config; also names the shared tmux session |
| `<city-dir>` | the city's state directory (config, repo mirrors, agent worktrees) |
| `<rig>` | a consumer-repo-scoped sub-project within a city |
| `<host>` | a hostname / apex domain / cluster node |
| `<forge-url>` | base URL of the git forge (PR API) |
| `<model>` | an LLM model id / alias (resolved from config, never hardcoded in code) |
| `<prefix>` | an issue-tracker project prefix — part of the opaque issue id, never parsed or stripped by `<cli>` |
| `<branch>` | a git branch / ref name |
| `<slug>` | a short session identifier (often the full issue id, e.g. `<prefix>-1234`) |
| `<session>` | a live session name, `<role>_<slug>` |

### 0.2 MUST vs SHOULD

- **MUST** — a load-bearing invariant the reimplementation cannot violate
  without breaking a contract, a safety property, or fleet coordination.
- **SHOULD** — a strong convention/heuristic/recommendation; deviations are
  allowed with cause but the default is to follow it.


---

## 1. System overview

gorkorch is **phase-1 ergonomics**, not a controller. The design axioms:

- **No daemon. No supervisor. No local issue store.** A session is a tmux
  window; an agent works in an isolated git worktree; inter-session "nudges"
  are `tmux send-keys`.
- **The directory is the schema.** A role is a directory under `roles/`; a
  runtime is a pluggable adapter module. Adding either is a filesystem act,
  not a registration/migration step.
- **An LLM "deacon" plays the reconciler** that a controller daemon would play
  in a heavier system: it scans tracker state (via its own tools) and
  dispatches ephemeral agents.
- **Orchestration code carries zero deployment identity.** All site-specific
  values live in configuration; the "fork test" (run unchanged on a new
  deployment with config-only edits) must pass.
- **Work tracking is external, optional, and opaque.** Agents may use an
  issue tracker through their own tools; `<cli>` never interacts with it.
  Any issue reference reaches the agent as `--first-action` prose; the slug
  convention (slug = the full issue id, opaque to `<cli>`) is what
  correlates a session to an issue. Convention: one issue per worker
  session.

### 1.1 Example roles

Roles are config-owned: `<cli>` hardcodes no role names. The roles below are
an example set that `<cli> setup` can install.

**polecat** solves one issue end to end.
**reviewer** spawned to help ensure adherence to requirements, provides a SHIP/REJECT/QUESTION verdict.
**refinery** batches reviewer-approved, integration-green candidates and fast-forwards the integration base.
**deacon** coordinates execution by spawning agents and coordinating dependencies and capacity.
**mayor** human interface and top level coordinator who prioritizes human intent.
**architect** planning agent that plans technical direction on critical decisions before work dispatch.
**crew** is a persistent agent for human interaction for focused meatbag director work that is not distracted by high level coordination activities.
**decomposer** splits oversized issues into children.

### 1.2 spawn mechanism
A spawn creates `<city-dir>/worktrees/<role>_<slug>/` (a detached-HEAD
worktree added from the city's mirror of `<target-repo>`) + a tmux window in
the shared `<city>` session + a runtime process (Claude Code / cursor /
opencode) whose **system prompt is composed at spawn time** and whose
**first user turn** is composed per §2.1.

---

## 2. CLI contract

The CLI name is fork-chosen; this spec writes it `<cli>`.
The name must not overlap with standard tooling — for example `agent` would
duplicate cursor's name.

```
<cli> [-h] {spawn,send,list,kill,close,usage,watch,whoami,setup} ...
  Spawn + manage LLM agent sessions in git worktrees + tmux.
```

**Exit-code convention.** Exit codes are the machine contract (agents branch
on them); stderr is human-only prose. Shared core across all commands:
`0` ok; `1` reserved for unexpected crashes (never assigned a meaning);
`2` generic error / bad arguments. Command-specific meanings start at `3`.
Across `send`/`kill`/`close`: `3` = precondition refused (overridable);
`4` = target not found.

### 2.1 `<cli> spawn <role> <slug>`

Create a worktree + tmux window + runtime session.

```
positional:
  role     Role name (a directory under roles/).
  slug     Short session id; combined with role for the tmux window name +
           worktree dir.

options:
  --repo REPO               Target repo path. Default: resolved from deployment
                            config, not cwd.
  --branch BRANCH           Branch/ref the worktree checks out. Default: the
                            repo's default branch from deployment config.
  --first-action TEXT       Prose injected as the session's first instruction.
                            Per-role defaults may come from city config.
  --roles-dir DIR           Directory of role prompts. Default: <repo-root>/roles.
  --env KEY=VALUE           Repeatable. Extra env injected into the window,
                            merged over config-provided env (CLI wins).
  --switch                  Jump the attached tmux client to the new window.
                            Default off (operator view preserved).
  --dry-run                 Print the plan; touch nothing.
  --runtime {claude-code,cursor,opencode}
                            Runtime to launch. When omitted: the per-role
                            runtime from deployment config, then the configured
                            fallback.
  --model MODEL             Model override. Resolution precedence: CLI > config.
  --input-wait-timeout S    Seconds to wait for the TUI input-ready state before
                            paste-injecting the first turn (claude-code 15s,
                            cursor 45s defaults).
  --reuse-worktree          Respawn into an existing worktree (death-respawn);
                            skips `git worktree add`; tmux window must be absent.
```

**First-turn composition.** The first user turn is the `--first-action`
prose, verbatim — `<cli>` never validates or augments it; any issue
reference is just part of the text. When the flag is omitted, spawn falls
back to the per-role default first turn from city config, then to the
spec-fixed generic line "Follow your role prompt." — the first turn is
always non-empty, delivered as a single paste-inject (literal text +
separate Enter).

**Identity env.** Spawn injects spec-fixed variables into the window:
`AGENT_ROLE`, `AGENT_SLUG`, `AGENT_SESSION` (= `<role>_<slug>`), and
`AGENT_CITY` — inherited by the runtime and every child process, so an
agent can always learn its own name. The variable names never derive from
`<cli>`, keeping role prompts portable across forks.

**Exit codes:** `0` ok; `2` generic / name collision / model-unknown;
`3` a protected main checkout has divergent local work; `4` pre-spawn hook
aborted; `5` worktree-checkout drift.

### 2.2 `<cli> send <session> <text>`

Deliver a prompt to a running session via tmux paste-inject.

```
positional: session (e.g. polecat_<prefix>-1234), text
options: --force-mid-turn   Send even if the pane shows Running (best-effort).
```

Refuses by default when the pane is mid-turn; runtime-aware liveness detection.

**Exit codes:** `0` delivered; `2` generic; `3` refused mid-turn (pane busy;
`--force-mid-turn` overrides); `4` session not found or ambiguous.

### 2.3 `<cli> list [--output {table,json}]`

List live agent windows in the shared `<city>` session.

JSON output is the canonical machine contract; `table` is human-only and
carries no compatibility promise. Fields are deliberately limited to live
facts tmux reports directly — lightweight, easily inspectable, no stored
state and minimal parsing:

```json
{"session": "<city>", "windows": [
  {"index": 3, "name": "polecat_<prefix>-1234", "pid": 12345}
]}
```

The schema evolves additive-only; consumers MUST ignore unknown fields.

**Exit codes:** `0` ok — including an empty `windows` list when no agents or
no session exist (not an error); `2` generic.

### 2.4 `<cli> kill [session] [--repo R] [--force] [--all-stopped]`

Tear down a window and remove its worktree (`--force` for dirty;
`--all-stopped` reaps windows whose runtime process exited).

**Exit codes:** `0` ok; `2` generic; `3` refused: dirty worktree without
`--force`; `4` session not found.

### 2.5 `<cli> close [session]`

Close a window. No arg → self-close from the calling pane; with arg → close
that window (idle-reaper / deacon use). Refuses ambiguous targets. Removes the
worktree **before** killing the pane: in self-close, `<cli> close` runs inside
the pane it is about to kill, so kill-first would die mid-flight and leak the
worktree every time. Self-close MUST chdir out of the worktree (to
`<city-dir>` or `/`) before `git worktree remove`, which refuses to remove
the worktree it is run from. Ephemeral roles' worktrees are removed;
roles marked persistent in city config (examples: mayor, deacon, crew) keep
theirs.

**Exit codes:** `0` ok; `2` generic; `3` refused: ambiguous target (including
`$TMUX_PANE` self-resolution failure); `4` session not found.

### 2.6 `<cli> usage [--timeout S]`

Probe Claude `/usage` in a throwaway tmux window; emit single-line JSON of
5-hour-window + weekly remaining percentages. Exit `0` parsed / `2` format
changed / `3` couldn't reach Claude.

### 2.7 `<cli> watch [--interval S] [--idle-threshold K] [--reap] <window>`

Block-poll `<cli> list` for a single watched window; a blocking foreground
tool (a building block callers compose), never a daemon.

Idle detection reuses the runtime-aware pane classifier from `send`,
inverted: the window is idle after `--idle-threshold` consecutive idle
polls. Idle-detection patterns ("waiting for user input") are configured
per-runtime in city config, with reasonable defaults shipped.

With `--reap`: when the window crosses the idle threshold, close it (the
equivalent of `<cli> close <window>`, so persistent-role worktree rules
apply) and exit. The named window is reaped regardless of role — naming it
was the opt-in.

**Exit codes:** `0` the watched window disappeared (or was reaped); `2`
generic; `4` window not found at first poll.

### 2.8 `<cli> whoami [--output {table,json}]`

Print the calling session's identity — role, slug, session, city — resolved
via `$TMUX_PANE` (same mechanism as self-close), splitting the window name
on the first underscore. A fallback for when the identity env was scrubbed.

**Exit codes:** `0` ok; `2` generic; `4` not inside a managed agent window.

### 2.9 `<cli> setup [--runtime r] [--model m] [--city] [--rig] [...]`

SHOULD check that `<cli>` is on PATH.
SHOULD deploy example/override configs into `<city-dir>` (creating the dir if
needed).
SHOULD offer to register the city into XDG config (optional).
SHOULD offer to register the rig into the city config (optional).
SHOULD set up example agent prompts if requested.
SHOULD set up the repo mirror under `<city-dir>`, referencing the main
checkout, for agent worktrees to branch off of.


---

## 3. Prompt composition ("city" + "rig")

### 3.1 City / rig mapping

**city** and **rig** come from the Gas City vocabulary
**City** is the top-level orchestration config.
**Rig** is a scoped per-repo sub-project.
gorkorch has no first-class multi-host rig today, but
the **prompt-composition layering is exactly this split**:

- **City layer = fleet-owned, shared across every consumer repo.**
  Contains configuration for
  - what agent roles exist
  - is a given agent ephemeral
  - what prompts should always be used for a role.
  - for non-ephemeral agents should they be spawned at startup
  - what persistent named agents should exist.
  - prompt composition order and selection: example user agents.md, city agents.md, role agents.md, repo agents.md

- **Rig layer = consumer-repo-specific.**
  repo specific config: its paths, forge, workflows/formulas, roles, specific prompt additions.


### 3.2 Composition algorithm

The system prompt is a dumb concatenation — `cat`-equivalent. No templating
or variable interpolation, ever: anything dynamic reaches the agent via the
identity env (§2.1), and a fork wanting dynamic prompts generates layer
files before spawn rather than teaching `<cli>` a template language.

- The ordered layer list lives in city config; the spec fixes only the
  default order: user → city → role → rig/repo (general to specific, most
  specific last).
- Each layer resolves to one file. The role layer is the fixed filename
  `roles/<role>/agents.md`; other files in the role dir are supporting docs
  the prompt may reference, never auto-included. The rig/repo layer is read
  from the worktree content itself (example: `AGENTS.md`), so repo prompt
  additions version with the branch the agent is on — not from the main
  checkout.
- A missing layer file is skipped silently; absent layers are the normal
  case (example: a repo with no `AGENTS.md`). `--dry-run` and a spawn log
  line list each layer path and whether it resolved.
- Present layers are joined by blank lines with no added framing — what the
  author wrote is what the agent reads. The result is written once to the
  spawn artifact and handed to the runtime adapter (§3.3).

### 3.3 Example prompt delivery

- **claude-code:** written to `<worktree>/.gorkorch/.spawn/system-prompt.md`,
  passed as `--append-system-prompt-file`.
- **cursor:** written to `<worktree>/.cursor/rules/role.md` with
  `alwaysApply: true`.
- **opencode:** written to `<worktree>/.opencode/agents/<role>.md` (agent
  definition generated from config, never authored in role prompts).

The runtime adapter never independently fetches guidelines — spawn passes the
composed result.

---

## 4. MUST/SHOULD inventory

- MUST treat all orchestration-layer deployment identity as configuration, never code
- MUST have a defined schema for config (city and rig); config keys mentioned in this spec are illustrative examples
- MUST spawn each agent as one git worktree + one tmux window + one runtime session in a single `<cli> spawn <role> <slug>`.
- MUST normalize the slug once, stripping a redundant leading `<role>_` so `polecat_polecat_*` worktrees never form.
- MUST name sessions `<role>_<slug>` uniformly (tmux window, worktree dir, `<session>` args); role names MUST NOT contain `_`, the slug is unrestricted — the name parses unambiguously on the first underscore.
- MUST inject spec-fixed identity env (`AGENT_ROLE`, `AGENT_SLUG`, `AGENT_SESSION`, `AGENT_CITY`) into every agent window; the variable names never derive from `<cli>`.
- SHOULD provide `<cli> whoami` resolving identity via `$TMUX_PANE`, as a fallback when the identity env is scrubbed.
- MUST refuse to spawn (exit 2) when the worktree dir exists without `--reuse-worktree`, or when a tmux window of that name exists.
- SHOULD support pre-spawn hook
- MUST compose the system prompt and write it before handing a path to the runtime adapter.
- MUST compose by plain concatenation of the configured layer files (default order user → city → role → rig/repo), blank-line joined, no templating or interpolation.
- MUST resolve the role layer to the fixed filename `roles/<role>/agents.md`; other files in the role dir are never auto-included.
- MUST skip absent layer files silently; `--dry-run` lists each layer path and whether it resolved.
- SHOULD read the rig/repo layer from the worktree content (it versions with the branch), never from the main checkout.
- MUST resolve the spawn model by precedence cli > config
- MUST allow env cli and config overrides, config overrides should follow a precedence order preferring more specific over less
- SHOULD best-effort remove a partially-created worktree when spawn aborts after worktree-add
- MUST support `--dry-run` that prints the full plan (example: worktree add, tmux, env,runtime,  model, first turn, prompt composition) and touches nothing
- SHOULD leave the operator's tmux view alone by default, jumping clients only on `--switch`.
- MUST keep arguments (example: role prompts) under the tmux command-arg length limit (example: a 16KB prompt could break spawn via tmux "command too long"); deliver the prompt by file path, not argv.
- SHOULD allow runtimes to be added through config only (examples: opencode, claude, cursor)
- MUST require a runtime to be TUI-in-tmux compatible (`<cli> send` paste-inject + `tmux capture-pane`); forbid ACP / headless / WebSocket transports that route I/O off the pane. MCP servers consumed by a TUI runtime are allowed.
- SHOULD set claude code example build argv `claude --dangerously-skip-permissions --disallowedTools AskUserQuestion --settings <fleet-settings> --name <role>_<slug> --append-system-prompt-file <path> <first_turn>` (+ `--model`).
- claude-code: MUST disable `AskUserQuestion` so an unattended pane never stalls on a dialog.
- claude-code: SHOULD recommend args in examples/config to disable unneeded MCP plugins (example: playwright) that could cause unneeded memory pressure.
- claude-code: SHOULD inject `CLAUDE_CODE_ENABLE_PROMPT_SUGGESTION=false` so cross-pane capture cannot misread ghost-text as a directive.
- claude-code: SHOULD poll the pane post-spawn and auto-accept the bypass-permissions dialog within 15s, failing open with a WARN on timeout.
- cursor: SHOULD launch the bare `cursor-agent` TUI (never `-p`/headless),
- cursor: SHOULD pre-trust the worktree by writing (example: writing ~/.cursor/projects/<sanitized>/.workspace-trusted)
- cursor: SHOULD paste-inject the first turn after input-ready: literal text, settle, then a SEPARATE Enter (bracketed paste absorbs an inline Enter); poll input-ready up to 45s, extending while workspace-trust progresses.
- opencode: SHOULD launch with appropriate settings/config (example:the `opencode --agent <role>` TUI (permissions in the agent file, no skip-permissions flag), writing `<worktree>/.opencode/agents/<role>.md` and an opencode.json with permission.question: deny + an external_directory allowlist. )
- opencode: SHOULD keep adapters free of hardcoded cluster identity (no hardcoded vLLM host).
- SHOULD include example prompts/first turn that instruct roles to `<cli> close` as the last act
- SHOULD add the worktree with `git worktree add --detach <resolved-sha>`, never retargeting the shared main HEAD; resolve the ref then verify the worktree HEAD matches, raising on drift.
- SHOULD default the worktree to detached HEAD at the integration tip;
- MUST add agent worktrees against the city-dir mirror, never against the main checkout, so direct edits in the main checkout keep working exactly as before `<cli>` setup.
- SHOULD keep mirrors and agent worktrees under `<city-dir>` (example: `<city-dir>/mirrors/<repo>`, `<city-dir>/worktrees/<role>_<slug>`), with the mirror referencing the main checkout.
- SHOULD FF-check mirror before worktree create
- SHOULD protect the main checkout from agent git-writes

- SHOULD use one shared detached tmux session named based on city creating it lazily with a placeholder window
- SHOULD have optional config to reap default first window once a real agent starts.
- SHOULD create each window with `tmux new-window -d` at the worktree cwd, injecting role/runtime env via one `-e KEY=VALUE` per entry.
- SHOULD reject a `tmux new-window` command string over 8192 bytes (`TMUX_COMMAND_MAX_BYTES`) with an actionable error.
- SHOULD send a nudge as literal text (`send-keys -l`) followed by a SEPARATE Enter (bracketed paste absorbs an inline Enter).
- SHOULD classify a pane mid-turn runtime-aware (cursor spinner+Running+tokens; claude-code braille spinner + activity verbs), treating end-of-turn footers as idle, and detect cursor background-shell work so an idle prompt with work in flight isn't misclassified.
- SHOULD refuse `<cli> send` mid-turn by default, overridable with `--force-mid-turn`, reporting a busy-detail snippet.
- SHOULD resolve the calling pane's own window for self-close via `$TMUX_PANE`, returning None on any ambiguity so close refuses rather than killing the wrong window.
- MUST, in self-close, chdir out of the worktree before `git worktree remove` (git refuses to remove the worktree it is run from), keeping the remove-before-kill order because close dies with its own pane.
- MUST provide clear error reporting and exit codes: shared core `0` ok / `1` reserved for unexpected crashes (never assigned a meaning) / `2` generic or bad arguments, with command-specific meanings starting at `3`.
- MUST align `3` = precondition refused (overridable) and `4` = target not found across `send`/`kill`/`close`, so callers (deacon, idle-reaper, watch loops) can distinguish "busy, retry later" from "gone" without parsing stderr.
- MUST treat `list --output json` as the canonical machine interface: an object envelope `{session, windows[]}` evolving additive-only, with window fields limited to live tmux facts (index, name, pid) — no stored state.
- SHOULD expose `-h`/`--help` as a success facility — written to stdout with exit `0`, at both the top level and per command (`<cli> <command> -h`). Top-level help documents the prompt-layer model (default order, per-role override, and that the rig/repo layer is the worktree's `AGENTS.md`). Bad arguments and unknown commands stay on stderr with exit `2`; explicit help is never an error.
- SHOULD support memory cap if available via cgroup to be enabled/configured
- SHOULD avoid frontmatter in prompts, only put models/settings in config files.
