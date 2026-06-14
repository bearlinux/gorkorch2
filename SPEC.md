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
| `<city-dir>` | the city's directory: holds its config (`city.yaml`), city/role prompt layers, repo mirrors, and agent worktrees |
| `<cities-file>` | host registry of `<city-dir>` paths + a default (`${XDG_CONFIG_HOME:-~/.config}/<cli>/cities.yaml`) |
| `<rig>` | a consumer-repo-scoped sub-project — **1:1 with a repo** (config is the `repos.<name>` record; prompt is the worktree's `AGENTS.md`) |
| `<host>` | a hostname / apex domain / cluster node |
| `<forge-url>` | base URL of the git forge (PR API) |
| `<model>` | an LLM model id, resolved per-runtime from config (no alias list, never hardcoded in code); referenced bare or as a `<runtime>:<model>` tuple |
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
an example set that `<cli> config city` can install.

**polecat** solves one issue end to end.
**reviewer** spawned to help ensure adherence to requirements, provides a SHIP/REJECT/QUESTION verdict.
**refinery** batches reviewer-approved, integration-green candidates and fast-forwards the integration base.
**deacon** coordinates execution by spawning agents and coordinating dependencies and capacity.
**mayor** human interface and top level coordinator who prioritizes human intent.
**architect** planning agent that plans technical direction on critical decisions before work dispatch.
**crew** is a long-lived agent for human interaction for focused meatbag director work that is not distracted by high level coordination activities.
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
<cli> [-h] {spawn,send,list,kill,close,usage,watch,whoami,config} ...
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
  --repo REPO               Target repo NAME (key under `.repos`). Default:
                            `.default_repo`, not cwd.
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
  --model MODEL             Model override — a runtime-scoped id, or a
                            `<runtime>:<model>` tuple (the runtime part selects
                            and validates the runtime; the id is passed through,
                            never matched against an alias list). Resolution: CLI
                            > `.roles.<role>.runtime_overrides.default_model` > `.runtimes.<rt>.default_model`
                            > the runtime's built-in default.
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

**Model resolution.** Models are per-runtime: a runtime may declare
`.runtimes.<rt>.default_model`; there is no top-level alias map and no known-set
list. A model reference is a bare id (resolved within the active runtime) or a
`<runtime>:<model>` tuple (the runtime part is validated against `.runtimes`; the
id is passed through to the runtime, never validated by `<cli>`). Precedence:
`--model` > `.roles.<role>.runtime_overrides.default_model` > `.runtimes.<rt>.default_model` > the runtime's
built-in default.

**Runtime launch extras.** `.runtimes.<rt>.extra_args` (a list) is appended to
the runtime argv as extra flags, before any trailing positional the adapter
requires; `.runtimes.<rt>.extra_env` (a map) is merged into the window env
(precedence `.env` < `extra_env` < `--env`; identity env is not overridable).
Both support `${var}` interpolation.

**Runtime overrides.** A role may override any runtime attribute via
`.roles.<role>.runtime_overrides` (same shape as a `.runtimes.<rt>` record): the
effective runtime config for a spawn is the selected runtime merged with the
role's overrides — scalars and lists (`default_model`, `bin`, `extra_args`)
**replace**, maps (`extra_env`) **shallow-merge**. This covers `default_model`,
`extra_args`/`extra_env`, the hooks, etc., so per-role tuning needs no
special-casing. (`runtime` is configured via `--bin` defaulting to the runtime
name; profiles — a named, reusable override set — are deferred.)

**Variable interpolation (`${var}`).** Used **only** by `extra_args`,
`extra_env`, and the structured hook args (below) — never by prompt composition
(§3.2). `${name}` resolves from the resolved spawn context (lookup: a CLI arg /
resolved scalar → the selected repo's fields → a top-level config scalar → the
window env). The documented scalar set is `role`, `slug`, `session`, `city`,
`city_dir`, `repo`, `repo_path`, `branch`, `runtime`, `model`, `worktree` (the
planned path), `mirror`, `forge_url`, `first_action`, `roles_dir`; env keys
(incl. `PATH`) are addressable by name. Literal `$` is `$$`, literal `${` is
`$${`; an unknown variable aborts the spawn (exit `2`). `extra_env` values
interpolate acyclically (they do not see other `extra_env` keys).

**Hooks.** Two optional **per-runtime** hook points —
`.runtimes.<rt>.pre_spawn_hook` and `.runtimes.<rt>.pre_runtime_hook`
(role-overridable via `runtime_overrides`) — each a script path (string) or
`{script, args}` whose args are `${var}`-interpolated:
- `pre_spawn_hook` — runs after variables resolve and **before** `git worktree
  add` (cwd `<city-dir>`); a cheap gate. Non-zero exit aborts the spawn (exit
  `4`) before any side effects.
- `pre_runtime_hook` — runs **after** worktree add but **before** prompt
  composition and the runtime launch (cwd `<worktree>`); use it to write custom
  runtime files, **including layer files the prompt then picks up** (§3.2).
  Non-zero exit removes the worktree and aborts (exit `4`).

So the spawn order is: resolve vars → `pre_spawn_hook` → worktree add →
`pre_runtime_hook` → compose prompt → launch runtime. `--dry-run` prints each
resolved hook (script + interpolated args) and runs nothing.

**Exit codes:** `0` ok; `2` generic / name collision / unknown `${var}` in a
hook or extra-arg/env; `3` a protected main checkout has divergent local work;
`4` pre-spawn hook aborted; `5` worktree-checkout drift.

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
the worktree it is run from. Roles default to ephemeral (worktree removed);
roles with `keep_worktree: true` in city config (examples: mayor, deacon, crew)
keep theirs.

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
equivalent of `<cli> close <window>`, so `keep_worktree` rules
apply) and exit. The named window is reaped regardless of role — naming it
was the opt-in.

**Exit codes:** `0` the watched window disappeared (or was reaped); `2`
generic; `4` window not found at first poll.

### 2.8 `<cli> whoami [--output {table,json}]`

Print the calling session's identity — role, slug, session, city — resolved
via `$TMUX_PANE` (same mechanism as self-close), splitting the window name
on the first underscore. A fallback for when the identity env was scrubbed.

**Exit codes:** `0` ok; `2` generic; `4` not inside a managed agent window.

### 2.9 `<cli> config {city,repo,runtime}`

Write/merge config. The **sub-noun is the config layer**, the positional `<name>`
is the instance, and each sub-noun's flags are exactly that layer's attributes —
no flag spans two nouns. This replaces the old `setup` verb; first-run bootstrap
folds into `config city`. Every form is **create-or-merge**: only named keys are
set, all other keys preserved, idempotent; an existing file is backed up to
`<file>.bak` and the merged result is validated against the embedded schema
before writing (schema-invalid → exit `2`). `--dry-run` prints the merged result
and writes nothing. Deletion and fine edits are left to hand-editing the
(commented) file.

```
<cli> config city <name> [--city-dir DIR] [--default-runtime NAME]
                         [--no-examples] [--no-register] [--force] [--dry-run]
   <name>           -> .city ; create/locate the city-dir, deploy examples,
                       register the dir path in <cities-file> (default-if-unset)
   --no-register    -> write only inside <city-dir>; touch no shared/user-level
                       file (drive selection via GORK_CITY_DIR / CWD discovery)

<cli> config repo <name> --path PATH [--branch NAME] [--forge-url URL] [--default]
                         [--no-mirror] [--city NAME | --city-dir DIR] [--dry-run]
   <name>,--path    -> .repos.<name>.{path, default_branch}  (branch: checkout HEAD, else master)
   --default        -> .default_repo = <name>  (else set only if unset)

<cli> config runtime <name> [--bin PATH] [--default-model ID] [--extra-arg ARG]
                            [--extra-env K=V] [--city NAME | --city-dir DIR] [--dry-run]
   <name>           -> .runtimes.<name> ; --bin defaults to <name> (set only if the binary differs)
   --extra-arg/env  -> append/set .runtimes.<name>.{extra_args[], extra_env{}}  (repeatable)
```

**Target city.** `config city <name>` targets the city it names (find-or-create).
`config repo` / `config runtime` operate *inside* a city, resolved like `spawn`
(`GORK_CITY_FILE` > `GORK_CITY_DIR` > CWD discovery > `<cities-file>` default >
XDG fallback) and overridable with `--city` / `--city-dir`; the chosen city, and
how it was chosen, is echoed on every write.

- MUST keep each sub-noun's flags scoped to that layer's attributes; `--city` /
  `--city-dir` is a context selector, never a layer attribute.
- MUST register a city by appending its `<city-dir>` path to `<cities-file>`
  (idempotent), setting the registry `default` when none is set — UNLESS
  `--no-register`, which writes only inside the `<city-dir>` and touches no
  shared/user-level file (a work-dir-only deployment driven by `GORK_CITY_DIR` /
  `GORK_CITY_FILE` / CWD discovery).
- MUST refuse (exit `3`) when 2+ cities are registered and none is pinned by env
  / CWD / `--city` — a non-default target city is always an explicit choice.
- MUST require `--path` for a new repo (else exit `3`); `--bin` defaults to the
  runtime `<name>`. MUST refuse (exit `3`) to overwrite an already-set `.city`
  without `--force`.
- MUST set `.default_repo` (and the registry `default`) only when unset, unless
  the corresponding flag is given.
- SHOULD set up the repo mirror under `<city-dir>` on `config repo` (skip with
  `--no-mirror`).

**Exit codes:** `0` ok; `2` generic / bad args / schema-invalid; `3` refused
(ambiguous target city, clobber `.city` without `--force`, or a new repo missing
its required `--path`).


---

## 3. Prompt composition ("city" + "rig")

### 3.1 Config topology & city / rig mapping

**city** and **rig** come from the Gas City vocabulary. **City** is the
top-level orchestration config; **rig ≡ repo** (1:1) — a consumer-repo-scoped
slice of the city.

**Where config lives.**
- `<city-dir>/city.yaml` holds all config except prompts (`city`, `roles`,
  `runtimes`, `repos`, `layers`, defaults). This is the file `<cli>` reads.
- `<cities-file>` is the host registry: a list of `<city-dir>` paths + a default.
- Prompts live in `<city-dir>` subdirs — city layer `<city-dir>/city.agents.md`,
  role layer `<roles-dir>/<role>/agents.md` (`<roles-dir>` = `--roles-dir` or
  `<city-dir>/roles`); the user layer is host-global and the rig/repo layer is
  the worktree's `AGENTS.md` (§3.2).
- There is **no** separate live rig file: a rig's config is its `repos.<name>`
  record (`path`, `default_branch`, `forge_url`, optional overrides) — no key is
  declared in two places.

**Active-config resolution** (first hit wins): `GORK_CITY_FILE` (a direct
`city.yaml`) > `GORK_CITY_DIR` (its dir) > CWD discovery (nearest `city.yaml` at
or above `$PWD`, git-`.git`-style) > `<cities-file>` default > the XDG fallback
city-dir. Every hard-coded path has an env/config override and all defaults are
XDG-aware; the legacy `GORK_CONFIG` is retired.

**Prompt-composition layering** (the city/rig split applied to prompts):

- **City layer = fleet-owned, shared across every consumer repo.**
  Configures what agent roles exist, each role's worktree retention
  (`keep_worktree`), what prompts a role always uses, and the prompt composition
  order/selection (example: user agents.md, city agents.md, role agents.md, repo
  agents.md).

- **Rig/repo layer = consumer-repo-specific.**
  The worktree's `AGENTS.md` (prompt, versioned with the branch) plus the repo's
  `repos.<name>` config record (paths, forge, optional role/prompt additions).


### 3.2 Composition algorithm

The system prompt is a dumb concatenation — `cat`-equivalent. No templating
or variable interpolation, ever: anything dynamic reaches the agent via the
identity env (§2.1), and a fork wanting dynamic prompts generates layer
files before spawn rather than teaching `<cli>` a template language. (The bounded
`${var}` facility for `extra_args` / `extra_env` / hook args in §2.1 is a separate
surface — it never reads or writes prompt files; the in-flow way to generate a
prompt layer is a `pre_runtime_hook` writing a layer file, below.)

- The ordered layer list lives in city config; the spec fixes only the
  default order: user → city → role → rig/repo (general to specific, most
  specific last).
- Each layer name in `.layers` resolves to one file. Built-in layers resolve by
  convention: `user` → host file, `city` → `<city-dir>/city.agents.md`, `role` →
  `<roles-dir>/<role>/agents.md` (other files in the role dir are supporting docs,
  never auto-included), `repo` → the worktree's `AGENTS.md` (so repo prompt
  additions version with the branch, not the main checkout). A custom layer, or a
  relocated built-in, takes its location from a `.layer_files` entry
  `{name, path, relative_to?}`: `path` is used as-is when absolute, else resolved
  against `relative_to` (`worktree` / `city_dir` / `role_dir` / `home` / `cwd`),
  which is required only for a relative `path`.
- Composition runs **after** the `pre_runtime_hook` (§2.1) and before the runtime
  launches, so a layer file the hook generated in the worktree (a custom layer,
  or `AGENTS.md`) is included.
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
- MUST ship a defined schema for each config file (`city.yaml`, `cities.yaml`) — a draft-07 JSON Schema embedded in every impl — and validate the merged config before `<cli> config` writes it; config keys mentioned in this spec are illustrative beyond the schema
- MUST spawn each agent as one git worktree + one tmux window + one runtime session in a single `<cli> spawn <role> <slug>`.
- MUST normalize the slug once, stripping a redundant leading `<role>_` so `polecat_polecat_*` worktrees never form.
- MUST name sessions `<role>_<slug>` uniformly (tmux window, worktree dir, `<session>` args); role names MUST NOT contain `_`, the slug is unrestricted — the name parses unambiguously on the first underscore.
- MUST inject spec-fixed identity env (`AGENT_ROLE`, `AGENT_SLUG`, `AGENT_SESSION`, `AGENT_CITY`) into every agent window; the variable names never derive from `<cli>`.
- SHOULD provide `<cli> whoami` resolving identity via `$TMUX_PANE`, as a fallback when the identity env is scrubbed.
- MUST refuse to spawn (exit 2) when the worktree dir exists without `--reuse-worktree`, or when a tmux window of that name exists.
- SHOULD support two **per-runtime** hook points (`.runtimes.<rt>.pre_spawn_hook` / `.runtimes.<rt>.pre_runtime_hook`, role-overridable via `runtime_overrides`) — `pre_spawn_hook` (before `git worktree add`, cwd `<city-dir>`, a cheap gate) and `pre_runtime_hook` (after worktree add, **before** prompt composition + runtime launch, cwd `<worktree>`, for writing custom runtime files incl. layer files the prompt then includes) — each a script path or `{script, args}` with `${var}`-interpolated args; non-zero exit aborts (exit 4), and a `pre_runtime_hook` abort removes the worktree
- MUST order spawn: resolve vars → `pre_spawn_hook` → worktree add → `pre_runtime_hook` → compose prompt → launch runtime (so a `pre_runtime_hook`-generated layer file is composed in)
- MUST support `.roles.<role>.runtime_overrides` (same shape as a runtime record) overriding any runtime attribute for that role: scalars/lists replace, maps (`extra_env`) shallow-merge; this subsumes per-role model (`runtime_overrides.default_model`) and hooks. A new runtime's `--bin` defaults to the runtime name. (Named reusable profiles, and role autostart, are deferred.)
- MUST compose the system prompt and write it before handing a path to the runtime adapter.
- MUST compose by plain concatenation of the configured layer files (default order user → city → role → rig/repo), blank-line joined, no templating or interpolation.
- MUST resolve the role layer to `<roles-dir>/<role>/agents.md` (`<roles-dir>` = `--roles-dir` or `<city-dir>/roles`); other files in the role dir are never auto-included.
- MUST resolve `.layers` names to files: built-ins by convention (user/city/role/repo), and a custom or relocated layer from a `.layer_files` entry `{name, path, relative_to?}` — `path` absolute as-is, else resolved against `relative_to` (`worktree`/`city_dir`/`role_dir`/`home`/`cwd`), which is required only for a relative `path`.
- MUST skip absent layer files silently; `--dry-run` lists each layer path and whether it resolved.
- SHOULD read the rig/repo layer from the worktree content (it versions with the branch), never from the main checkout.
- MUST treat role worktree retention as `keep_worktree` (default false → removed on close/kill; true → kept); there is no separate `ephemeral`/`persistent` key.
- MUST resolve the spawn model per-runtime: precedence `--model` > `.roles.<role>.runtime_overrides.default_model` > `.runtimes.<rt>.default_model` > the runtime's built-in default; a `<runtime>:<model>` tuple selects/validates the runtime and the id is passed through (no top-level alias map, no known-set list, no model-unknown error)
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
- MUST add agent worktrees against the city-dir mirror, never against the main checkout, so direct edits in the main checkout keep working exactly as before `<cli> config city`.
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
- MUST resolve the active config by precedence `GORK_CITY_FILE` > `GORK_CITY_DIR` > CWD discovery (nearest `city.yaml` at/above `$PWD`) > `<cities-file>` default > XDG fallback; the legacy `GORK_CONFIG` is retired and every hard-coded path has an env/config override (XDG-aware defaults).
- MUST keep all config except prompts in `<city-dir>/city.yaml`, registered by path in `<cities-file>`; rig ≡ repo (one home `.repos.<name>`, no key declared twice).
- MUST expose config writes as `<cli> config {city,repo,runtime}` — the sub-noun is the config layer, the positional `<name>` the instance, each sub-noun's flags scoped to that layer (no flag spans two nouns); create-or-merge (only named keys set, others preserved, idempotent), `.bak` before editing, schema-validated before writing; `--dry-run` prints the merged result and writes nothing. `config city` registers the city-dir path in `<cities-file>` (default-if-unset) and folds in first-run bootstrap (replacing the old `setup` verb).
- MUST resolve the target city for `config repo` / `config runtime` like `spawn` (overridable with `--city` / `--city-dir`, echoed on write) and refuse (exit 3) when 2+ cities are registered and none is pinned by env / CWD / flag; MUST require `--path` for a new repo (a new runtime's `--bin` defaults to its `<name>`), and refuse (exit 3) to overwrite an already-set `.city` without `--force`.
- SHOULD support `config city --no-register` to skip the `<cities-file>` write entirely, so a deployment can operate purely from a work-dir city (selected via `GORK_CITY_DIR` / `GORK_CITY_FILE` / CWD discovery) without any shared/user-level config write.
- SHOULD support per-runtime `extra_args` (appended to argv before any trailing positional) and `extra_env` (merged `.env` < `extra_env` < `--env`).
- MUST scope `${var}` interpolation to `extra_args`, `extra_env`, and the `pre_spawn_hook` / `pre_runtime_hook` args only — never prompt files; `${name}` resolves from the spawn context, `$$`/`$${` escape, an unknown var aborts the spawn (exit 2), and `extra_env` interpolation is acyclic.
