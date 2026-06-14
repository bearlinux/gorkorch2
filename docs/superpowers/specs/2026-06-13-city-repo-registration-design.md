# gork — city + repo registration & config topology (design)

- **Date:** 2026-06-13
- **Status:** design — all open decisions resolved (§6); pending meatbag sign-off, then spec/impl work on `agents/setup-registration`.
- **Source of truth:** [`SPEC.md`](../../../SPEC.md) — this design rewrites **§2.9 (setup)**, parts of **§2.1 (spawn model resolution)** and **§3 (config topology)**, and adds rows to the **§4 MUST/SHOULD inventory**. No impl may invent behavior not landed in `SPEC.md`.
- **Decides:** how `gork setup` registers a **city** and a **repo (≡ rig)** from the CLI without hand-editing YAML, where config lives, and how models are configured.
- **Ships (PR artifacts):** a **JSON Schema (draft-07)** per config file — `config/schema/city.schema.json` and `config/schema/cities.schema.json` — embedded in every impl as the written shape contract; `gork setup` validates the config it writes against it, and conformance checks both the shipped examples and `setup` output.
- **Lands as:** spec-first → schema files → conformance cases → all five impls (bash reference first), green at each step.

## 0. Problem

Three gaps in the shipped system:

1. **`setup` can't register anything.** `--city` and `--rig` only print *"go edit the example yourself"* warnings (`impls/bash/gork:829-830`); `--runtime`/`--model` are parsed but unused (dead flags). `setup` can deploy the *example* config but cannot produce a *working* one.
2. **Config topology is wrong / ambiguous.** Config is read from `GORK_CONFIG` (`~/.config/gork/city.yaml`); there is no host-level registry of cities, and repo facts are **duplicated** across `config/city.example.yaml` (`.repos.<name>`) and an orphan `config/rig.example.yaml` the CLI never reads, with no defined source of truth and `forge_url` living *only* in the orphan.
3. **Models are mis-modelled.** A top-level `models:` alias map is detached from the runtimes that actually name those models; the same logical model has different ids per runtime.

This design fixes the **root** of all three, not just gap 1.

## 1. Cardinality & file topology (the contract)

### 1.1 Entities

| Entity | Cardinality | SSOT (authoritative location) | Relationships |
|---|---|---|---|
| host | 1 (this machine) | — | → N cities |
| **city registry** | 1 / host | `~/.config/gork/cities.yaml` | lists N city-dir **paths** + a default |
| **city** | N / host | dir `<city-dir>/`; config `<city-dir>/city.yaml` | registered by path in the registry; → N repos, roles, runtimes |
| **repo (≡ rig)** | N / city | `.repos.<name>` in `city.yaml` | → 1 mirror, 1 checkout, N worktrees |
| default_repo | 1 / city (pointer) | `.default_repo` in `city.yaml` | → one `.repos.<name>` |
| role (config) | N / city | `.roles.<name>` in `city.yaml` | `ephemeral`/`persistent`/`runtime`/`first_turn`/`layers` |
| runtime | N / city | `.runtimes.<name>` in `city.yaml` | `bin`, idle/midturn patterns; optional `default_model`, `extra_args`, `extra_env` |
| mirror | 1 / repo | `<city-dir>/mirrors/<name>` (fs, derived) | ← `.repos.<name>.path` |
| session / worktree | N / repo | `<city-dir>/worktrees/<role>_<slug>` (fs) | ← spawn |
| prompt · user layer | 1 / host | `~/.config/gork/user.agents.md` (or `.layer_files.user`) | — |
| prompt · city layer | 1 / city | `<city-dir>/city.agents.md` (or `.layer_files.city`) | — |
| prompt · role layer | 1 / role | `<city-dir>/roles/<role>/agents.md` | — |
| prompt · repo/rig layer | 1 / repo **per branch** | `<worktree>/AGENTS.md` | versions with the branch |

**rig ≡ repo (1:1).** A "rig" is the per-repo slice of the city — its `.repos.<name>` config record **plus** its branch-versioned `AGENTS.md` prompt. There is no separate live rig file and no `rigs/` directory of files; `config/rig.example.yaml` is demoted to a commented `.repos.<name>` snippet (or deleted), with its `forge_url` folded into `.repos.<name>`. No key is writable in two places. (If multi-rig-per-repo is ever needed it can be added later as a separate `.rigs` map keyed by name that *references* a repo — out of scope here.)

### 1.2 Two writable config files

- `~/.config/gork/cities.yaml` (i.e. `${XDG_CONFIG_HOME:-~/.config}/gork/cities.yaml`; override `GORK_CITIES_FILE`) — host registry, a list of **city-dir paths** + default:
  ```yaml
  cities:
    - /home/x0/.local/share/gork/mycity
    - /home/x0/.local/share/gork/other
  default: /home/x0/.local/share/gork/mycity
  ```
- `<city-dir>/city.yaml` — **all** config except prompts. Dropped vs. today: the top-level `models` map (folded into runtimes as `default_model`) and the self-referential `city_dir` key (the city-dir is simply the directory holding `city.yaml`; the registry records its path).
  ```yaml
  city: mycity
  default_runtime: claude-code
  fallback_runtime: claude-code
  layers: [user, city, role, repo]            # per-role override allowed (existing feature)
  roles:
    polecat:  { ephemeral: true,  runtime: claude-code, first_turn: "Follow your role prompt." }
    reviewer: { ephemeral: true,  runtime: claude-code }
    mayor:    { ephemeral: false, persistent: true }
    deacon:   { ephemeral: false, persistent: true }
  runtimes:
    claude-code:
      bin: claude
      default_model: claude-opus-4-8          # optional; passed through, gork does not validate it
      extra_args: ["--disallowedTools", "AskUserQuestion"]            # optional; appended to launch argv
      extra_env:  { CLAUDE_CODE_ENABLE_PROMPT_SUGGESTION: "false" }   # optional; merged into window env
      idle_patterns:    ["waiting for user input", "end of turn"]
      midturn_patterns: ["esc to interrupt", "tokens)"]
    cursor:
      bin: cursor-agent
      idle_patterns:    ["waiting for user input"]
      midturn_patterns: ["Running", "tokens"]
    opencode:
      bin: opencode
      idle_patterns:    ["waiting for user input"]
      midturn_patterns: ["working"]
  repos:
    myrepo: { path: /abs/path/to/checkout, default_branch: master, forge_url: https://git.example.com }
  default_repo: myrepo
  pre_spawn_hook:                              # optional; structured form (or a bare "path" string)
    script: /path/to/hook.sh
    args: ["--role", "${role}", "--repo", "${repo}", "--worktree", "${worktree}"]
  ```

### 1.3 Active-city / config resolution (replaces `GORK_CONFIG`)

To find the active `city.yaml` the CLI reads (in order; first hit wins):

1. `GORK_CITY_FILE` set → that file directly; its parent directory is the city-dir. The explicit-path escape hatch; **replaces the retired `GORK_CONFIG`**.
2. `GORK_CITY_DIR` set → `$GORK_CITY_DIR/city.yaml`.
3. **CWD discovery** — the nearest directory at or above `$PWD` that contains a `city.yaml` is the city-dir. Running `gork` anywhere inside a city-dir (including an agent's `worktrees/<session>/`) resolves to that city with no env needed; a non-city CWD (e.g. a consumer-repo checkout outside the city-dir) finds nothing and falls through.
4. else `cities.yaml` → `default` entry → `<that path>/city.yaml`.
5. else (nothing above) → the impl's default city-dir, so a never-set-up host still has a deterministic target.

Discovery (step 3) walks parent directories up to the filesystem root, mirroring git's `.git` lookup. Precedence is `GORK_CITY_FILE` > `GORK_CITY_DIR` > CWD discovery > registry default > fallback. `setup` chooses its **target** city-dir the same way when `--city-dir` is omitted, so registering from inside a city writes *that* city. This resolution is shared by all five impls, not just `setup`.

**Every hard-coded path has a variable override** (env or config) — no path is baked into code, and all defaults are XDG-aware:

| Path | Default | Override |
|---|---|---|
| registry file | `${XDG_CONFIG_HOME:-~/.config}/gork/cities.yaml` | env `GORK_CITIES_FILE` |
| active city config | `<city-dir>/city.yaml` | env `GORK_CITY_FILE` (direct file) — or `GORK_CITY_DIR` (its dir) |
| default city-dir (fallback) | `${XDG_DATA_HOME:-~/.local/share}/gork` | env `GORK_CITY_DIR` |
| user prompt layer | `${XDG_CONFIG_HOME:-~/.config}/gork/user.agents.md` | config `.layer_files.user` |
| city prompt layer | `<city-dir>/city.agents.md` | config `.layer_files.city` |

`GORK_CONFIG` is **retired**; migration is `GORK_CITY_FILE=<path/to/city.yaml>` for a direct file, or `GORK_CITY_DIR=<city-dir>` for the enclosing dir.

### 1.4 Schema artifacts (the written contract, shipped in the PR)

Each config file ships a **JSON Schema (draft-07)** as its authoritative shape — the SSOT for "what a valid config looks like." The §1/§2 tables and prose must agree with these files, and any future key is added to the schema in the same change. The schema files are **embedded in every impl** (alongside the already-embedded example config), and `gork setup` validates the config it produces against them before writing (see §4). Draft-07 (not 2020-12) is chosen for validator availability — see §6.

| Config file | Schema | Covers |
|---|---|---|
| `<city-dir>/city.yaml` | `config/schema/city.schema.json` | `city`, `default_runtime`, `fallback_runtime`, `layers`, `layer_files?`, `env?`, `roles{name:{ephemeral?, persistent?, runtime?, first_turn?, model?, layers?}}`, `runtimes{name:{bin, default_model?, extra_args?[], extra_env?{}, idle_patterns[], midturn_patterns[]}}`, `repos{name:{path, default_branch, forge_url?}}`, `default_repo?`, `pre_spawn_hook?: string \| {script, args[]}` |
| `~/.config/gork/cities.yaml` | `config/schema/cities.schema.json` | `cities: [path,…]`, `default?: path` |

JSON Schema (`.json`) is the canonical, most tool-compatible form; maintaining the source as YAML and generating JSON is acceptable. Validation is **structural** — it does not assert deployment values (paths, model ids), only shape, types, and required keys. Unknown top-level keys: the schema is permissive (`additionalProperties` allowed) so a fork can extend config without tripping validation, except where this design fixes a closed set (e.g. a repo record).

**Validator backend per impl** — every standalone binary stays self-contained; only the two *source* forms reach for a system validator:

| Impl | Form | Validator backend |
|---|---|---|
| bash | source script | `python3` + `jsonschema` (system; `check-jsonschema` accepted) — external; validation gated, skip-with-WARN if absent |
| python | source | `import jsonschema` |
| python | frozen binary | `jsonschema` bundled by PyInstaller (incl. its `jsonschema_specifications` data files) |
| go | binary | `github.com/santhosh-tekuri/jsonschema/v5` — pure-Go, compiled in |
| java / kotlin | native binary | a JVM validator (`com.networknt:json-schema-validator`) compiled in, with native-image reflection/resource config |

All backends support draft-07. Why `jsonschema`-the-library for the source forms: it is the only validator in **both** Red Hat and Ubuntu/Debian **base** repos (Fedora 42 `python3-jsonschema` 4.23.0, Ubuntu 24.04 4.10.3, Debian 12 4.10.3), and `python3` is already a hard dependency; `check-jsonschema` (a brew formula) is accepted as a faster CLI path where present.

## 2. Spawn-time config: runtime record, interpolation, pre-spawn hook

The runtime record under `.runtimes.<name>` carries `bin` and the idle/midturn patterns (existing), plus optional `default_model` (§2.2), `extra_args` (§2.3), `extra_env` (§2.4). A shared **variable-interpolation** facility (§2.1) substitutes `${var}` from the resolved spawn context into `extra_args` entries, `extra_env` values, **and** `pre_spawn_hook.args` (§2.5). All are configuration-only — they keep deployment identity and tuning out of code (per the existing "runtimes added through config only" SHOULD). References to the gork spec are written `SPEC §X`; bare `§X` is this design doc.

### 2.1 Variable interpolation (shared facility)

Wherever this design allows `${name}` — `extra_args` (§2.3), `extra_env` (§2.4), `pre_spawn_hook.args` (§2.5) — references are substituted from the **resolved spawn context** by one routine each impl implements once.

- **Lookup order** for `name` (first match wins): a spawn CLI arg / resolved spawn scalar → the selected repo's scalar fields → a top-level config scalar → the window env. CLI args win over config because that is already the spawn resolution rule. This realizes "any var set in config, or overridden/passed by a spawn argument."
- **Documented spawn scalars** (stable, additive-only): `role`, `slug`, `session` (=`role_slug`), `city`, `city_dir`, `repo`, `repo_path`, `branch`, `runtime`, `model`, `worktree` (the *planned* path — not yet created at pre-spawn), `mirror`, `forge_url`, `first_action`, `roles_dir`, **`cwd`** (the directory `gork spawn` was invoked from). Window-env keys — `AGENT_*`, config `.env`, runtime `extra_env`, CLI `--env`, and thereby `PATH` — are addressable by their env name.
- **Escaping:** literal `$` is `$$`; a literal `${` is `$${`.
- **Unknown variable** → the spawn aborts with a clear, var-naming error **before** anything launches (exit `2`), so a typo fails loudly instead of expanding to empty.
- **Acyclicity:** `extra_env` values interpolate from the spawn scalars + the env layers *below* `extra_env` (identity env, city `.env`) and CLI `--env`, but **not** from other `extra_env` keys — so an env definition can reference `${cwd}`/`${repo_path}`/`${PATH}` without a self-reference cycle. `extra_args` and hook args, resolved after the env is composed, may reference the fully-resolved window env.

### 2.2 Models — under runtimes, no aliases, no list

Top-level `models:` is removed. A runtime optionally declares a `default_model`. There is **no** per-runtime known-set list — the runtime itself rejects an unknown id, so gork does not double-validate.

- **Reference syntax:** canonical tuple `runtime:id` (e.g. `claude-code:claude-opus-4-8`); a bare `id` resolves within the already-selected runtime. The **runtime** part is validated against `.runtimes` keys; the **id** part is passed through unchanged.
- **Spawn model resolution (revises SPEC §2.1):** runtime resolves first (`--runtime` > `.roles.<role>.runtime` > `.default_runtime` > `.fallback_runtime`); then the model: `--model` > `.roles.<role>.model` > `.runtimes.<rt>.default_model` > *nothing* (the runtime's own built-in default). A `R:id` tuple in any of these selects/validates runtime `R`.
- The previous SPEC exit-`2` "model-unknown" trigger is **removed** — gork no longer knows the valid set. Exit `2` stays generic.

### 2.3 `extra_args` — optional list of strings, interpolated

Appended to the runtime's launch argv as additional **runtime flags** — inserted after the adapter's own flags (incl. `--model`/`--append-system-prompt-file`) and **before** any trailing positional the adapter requires (e.g. claude-code's first-turn arg), so they never displace a positional. Each entry supports `${var}` interpolation (§2.1), so a deployment can add e.g. `--disallowedTools AskUserQuestion`, `--add-dir ${cwd}`, or `--foo ${repo_path}` via config rather than code. Absent → nothing appended. (The first turn is still delivered by file/paste per SPEC §2.1, never via `extra_args`.)

### 2.4 `extra_env` — optional map `KEY: VALUE`, interpolated

Merged into the spawned window's environment. Precedence (low → high, "more specific wins" per the existing env MUST): city-level `.env` < runtime `extra_env` < CLI `--env`. Each value supports `${var}` interpolation (§2.1) — e.g. `WORKDIR: ${worktree}`, `BASE: ${cwd}`, `EXTRA_PATH: ${PATH}` — resolved acyclically per §2.1. The spec-fixed identity env (`AGENT_ROLE`/`AGENT_SLUG`/`AGENT_SESSION`/`AGENT_CITY`) is set separately and is not overridable by `extra_env`. Absent → no added env.

### 2.5 `pre_spawn_hook` — structured, argument-bearing hook

Upgrades the existing scalar `pre_spawn_hook` (a bare script path) to a structured form that passes interpolated arguments. City-level (1 / city). Runs **after** spawn resolves all variables, **before** `git worktree add`; a non-zero exit aborts the spawn (exit `4`, per SPEC §2.1).

```yaml
pre_spawn_hook:
  script: /path/to/hook.sh
  args: ["--role", "${role}", "--repo", "${repo}", "--branch", "${branch}", "--worktree", "${worktree}", "--cwd", "${cwd}"]
```

- **Back-compat.** A bare string `pre_spawn_hook: /path/to/hook.sh` still works — shorthand for `{ script: <path>, args: [] }`.
- **Args** use the shared `${var}` interpolation (§2.1).
- **Hook invocation.** cwd = `<city-dir>`; the resolved window env is exported; the interpolated `args` are passed as argv.
- **`--dry-run`.** Prints the hook line — `script` + the fully-interpolated `args` — and runs nothing (consistent with SPEC §2.1's dry-run touching nothing).
- **No conflict with SPEC §3.2's "no templating, ever."** That axiom governs **prompt composition** (still a dumb `cat`). The `${var}` facility (§2.1) only ever touches hook args / `extra_args` / `extra_env`, never prompt files.
- **Config-authored, not a `setup` flag.** A script plus an interpolated arg list is awkward as CLI flags and is advanced/hand-tuned; `setup` adds no flag for it, but the JSON schema (§1.4) documents its shape and both forms validate.

## 3. `setup` CLI contract (rewrites §2.9)

```
gork setup [options]

  bootstrap (run by default; suppressible):
    --no-examples            skip deploying example config + prompt subdirs into <city-dir>
    --no-mirror              skip the repo-mirror setup

  city registration:
    --city NAME              .city                              (city.yaml)
    --city-dir DIR           locate/create the city-dir; register its PATH in the registry (cities.yaml)
    --runtime NAME           .default_runtime (+ .fallback_runtime if unset)   (city.yaml)
    --default-model RT:ID    .runtimes.<RT>.default_model       (city.yaml)
    --extra-arg RT:ARG       append ARG to .runtimes.<RT>.extra_args  (repeatable)        (city.yaml)
    --extra-env RT:KEY=VAL   set .runtimes.<RT>.extra_env.<KEY>       (repeatable)        (city.yaml)
    --force                  permit overwriting an already-set city scalar (.city)

  repo (≡ rig) registration:
    --repo NAME              selects .repos.<name>              (city.yaml)
    --repo-path PATH         .repos.<name>.path   (presence triggers a repo write)
    --branch NAME            .repos.<name>.default_branch       (default: detect checkout HEAD, else master)
    --forge-url URL          .repos.<name>.forge_url
    --default-repo           set .default_repo to this repo

  general:
    --dry-run                print planned actions + the merged result of both files; write nothing
    -h / --help
```

**Triggers.** Any city flag merges city scalars into `city.yaml`; `--repo-path` (with `--repo NAME`) merges the repo record; `--city-dir` (or creating a city-dir) appends its path to the registry. A plain `gork setup` with **no** registration flag behaves exactly as today (deploy examples + mirror) and **never** modifies `city.yaml` or `cities.yaml`.

**Qualified default flags.** `--default-repo` (sets `.default_repo`) and `--default-model RT:ID` (sets `.runtimes.<rt>.default_model`) are spelled out — no bare `--default` — because `default_repo`, `default_runtime`, `default_model`, and the registry `default` coexist and a bare flag would read ambiguously.

**Exit codes (revised §2.9):** `0` ok · `2` generic / bad-args · `3` refused — would clobber a set city scalar without `--force`, or a repo registration is missing its path (`--repo NAME` naming a not-yet-registered repo with no `--repo-path`).

## 4. Write semantics

- **Merge-update, never delete.** Only the named keys are set; every other key (roles, runtimes, other repos, layers) is preserved. Re-running with the same inputs is idempotent (same parsed result).
- **Set-if-unset pointers.** `.default_repo` is set only when currently unset, unless `--default-repo`. The registry `default` is set only when the registry has no default yet (re-pointing it later is a manual edit until a `--default-city` flag exists — see §6).
- **Clobber guard.** Overwriting an already-set **city scalar** (`.city`) requires `--force` (else exit `3`), so a re-run can't silently rename/relocate a city. Repo fields and `default_model` are plain merge-updates (no guard).
- **Fresh config.** If the target `city.yaml` does not exist and any registration flag is given, write a minimal **working** config: the city scalars from flags, the standard `runtimes:`/`roles:`/`layers:` blocks (from the embedded example), and `repos:`/`default_repo:` only from `--repo*`. No `<model>`-style placeholders and no example `myrepo` leak in.
- **Safety net (data MUST, comments SHOULD).** Data preservation across a merge is a **MUST**, locked by conformance asserting on **parsed values** (not text). Comment/formatting preservation is best-effort **SHOULD** — bash (`yq -i`) and Go (`yaml.Node`) keep comments; Python (PyYAML), Java/Kotlin (snakeyaml) may reflow. Before writing an **existing** file, copy it to `<file>.bak`. `--dry-run` prints the would-be merged content of both files and writes nothing.
- **Repo mirror.** Registering a repo with a path also ensures its mirror at `<city-dir>/mirrors/<name>` (unless `--no-mirror`), reusing the existing `ensure_mirror` path.
- **Schema-validate before writing.** `setup` validates the **merged result** of `city.yaml` (and `cities.yaml`) against the embedded schema (§1.4) before committing it; schema-invalid → abort with exit `2` naming the violation, writing nothing and leaving `.bak` untouched. So registration can never persist a malformed config. (Validation is on write, not on every read; the bash form gates this on its external `python3`+`jsonschema` and skips-with-WARN if absent.)

## 5. Conformance (the lock)

Extend `43-setup.sh`; add `44-setup-register.sh`. All assertions read back through **each impl's own config accessor** so every impl must agree on the resulting data (not formatting):

- register repo `c2` into an existing `city.yaml` → `.repos.c2` present; a pre-existing repo and unrelated keys (roles, runtimes, layers) intact; `.default_repo` unchanged.
- register a 2nd repo → 1st preserved; `--default-repo` flips `.default_repo`.
- idempotent re-run → identical parsed values.
- fresh-config-from-flags → a working `city.yaml`, no `<model>`/`myrepo` placeholders, runtimes/roles/layers present.
- overwrite set `.city` without `--force` → exit `3`; with `--force` → `0`.
- existing-file write creates `<file>.bak`.
- `--city-dir` registration appends the path to `cities.yaml`, sets `default` when the registry had none, and is idempotent (no duplicate path).
- config-resolution honors `GORK_CITY_DIR`, else **CWD discovery** (nearest `city.yaml` at/above `$PWD`), else the registry `default`; `setup` from inside a city-dir (no `--city-dir`) registers into that city.
- `--default-model claude-code:<id>` sets `.runtimes.claude-code.default_model`; spawn model resolution prefers `--model` > `role.model` > `default_model`.
- `--extra-arg claude-code:--foo` appends to `.runtimes.claude-code.extra_args` (repeat preserves order, idempotent on identical value); `--extra-env claude-code:K=V` sets `.runtimes.claude-code.extra_env.K`. A `--dry-run` spawn shows `extra_args` in the launch argv and `extra_env` in the window env, **with `${var}` expanded** — e.g. an `extra_arg` `--add-dir ${cwd}` shows the invocation cwd, an `extra_env` `BASE: ${repo_path}` shows the repo path, and an unknown `${nope}` aborts the spawn with exit `2`.
- plain `gork setup` (no registration flag) leaves `city.yaml`/`cities.yaml` byte-identical (or absent).
- `--dry-run` writes nothing.
- **pre-spawn hook** (extend `25-spawn-hook.sh`): the structured `{script, args}` form runs with `${...}` args interpolated from the resolved context (a spawn `--branch X` overrides `.repos.<repo>.default_branch` in `${branch}`); a non-zero hook exit aborts spawn with exit `4`; an unknown `${var}` aborts with exit `2`; the legacy bare-string form still runs; `--dry-run` shows the interpolated args and runs nothing.
- **schema validation** (`45-config-schema.sh`): every impl's `setup` validates against its embedded **draft-07** schema (§1.4) — valid `setup` output → exit `0`; a deliberately-malformed config (e.g. a repo record missing `path`) → `setup` aborts with exit `2`. Binary impls (go, java/kotlin native, python frozen) validate self-contained; the **bash** case is gated on `python3`+`jsonschema` and skips-with-WARN if absent. The shipped `config/*.example.yaml` are additionally cross-checked against `config/schema/*.schema.json` via `python3`+`jsonschema` (or `check-jsonschema`).

## 6. Implementation plan / order

Spec → conformance → **bash (reference)** → go → python → java → kotlin. Each impl gains:

1. A **config-write/merge** helper (bash: `yq -i`; Go: `yaml.Node`; Python: PyYAML load→merge→dump; Java/Kotlin: snakeyaml load→merge→dump) with `.bak`-before-write.
2. **Config-resolution** updated to `GORK_CITY_DIR/city.yaml` + `cities.yaml` registry default (retire/relegate `GORK_CONFIG`).
3. **Spawn** updated: runtime-scoped model resolution (`default_model` + `runtime:id` tuple; model-unknown exit-2 removed); a shared **`${var}` interpolation** routine (§2.1 — incl. `cwd`, acyclic env, unknown → exit `2`) applied to `.runtimes.<rt>.extra_args` (appended to launch argv before any trailing positional), `.runtimes.<rt>.extra_env` (merged `.env` < `extra_env` < CLI `--env`), and `pre_spawn_hook.args`; `pre_spawn_hook` accepts scalar **or** `{script, args}` and runs pre-worktree (abort → exit `4`); `--dry-run` shows the interpolated argv / env / hook line.
4. **Schema embed + validate**: embed `config/schema/*.schema.json`; `setup` validates its merged output against the embedded draft-07 schema before writing (invalid → exit `2`), via the per-impl validator backend (§1.4 — go `santhosh-tekuri/jsonschema/v5`, JVM `networknt`, python `jsonschema`/bundled, bash `python3`+`jsonschema`).
5. Extended `cmd_setup` (real registration) + the per-command help text.

Plus shared, impl-agnostic artifacts authored once: the draft-07 **schema files** in `config/schema/` (kept in lockstep with §1–§2), and the `45-config-schema` conformance case (per-impl setup validates internally; examples cross-checked externally).

The shared example moves: `config/city.example.yaml` gains `forge_url` under `.repos.<name>`, drops `city_dir` and top-level `models`, and nests `default_model` under the runtime; `config/rig.example.yaml` is demoted/removed; a `config/cities.example.yaml` is added. Standalone binaries already embed `config/` — the embed list updates accordingly.

### Decisions (all resolved)

- **`GORK_CONFIG` — RESOLVED: retired.** Replaced by explicit path overrides per the principle *every hard-coded path has a variable override* (§1.3 table): `GORK_CITY_FILE` (direct `city.yaml`), `GORK_CITY_DIR` (city-dir), `GORK_CITIES_FILE` (registry). Defaults are XDG-aware.
- **Registry `default` re-pointing — RESOLVED: first-city-wins + manual edit.** A `--default-city` flag is a later add if the need appears; not in this PR.
- **`--branch` default — RESOLVED:** detect the checkout's current HEAD branch, fall back to `master`.
- **Schema validator — RESOLVED.** Draft-07; per-impl backends (§1.4): source forms (bash, python) use the `jsonschema` library via `python3` (the only validator in both Red Hat and Ubuntu/Debian base; `check-jsonschema` accepted as a faster CLI), and the binaries pull in their own native libs (go `santhosh-tekuri/jsonschema/v5`; JVM `networknt`; python frozen bundles `jsonschema`). `yajsv`/`ajv-cli` dropped (absent from brew/RH/Ubuntu base). Schemas ship as canonical `.json`.

### Minor sub-decisions deferred to implementation (none block)

- Exact JVM validator lib + its GraalVM native-image reflection/resource config.
- Whether to add a `setup --no-validate` escape hatch.
- PyInstaller `datas` to bundle `jsonschema_specifications` for the frozen Python binary.
