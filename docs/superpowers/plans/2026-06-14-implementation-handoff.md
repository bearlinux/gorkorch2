# City + Repo Registration — Implementation Handoff

> **Purpose.** Carry-over for the *implementation* phase after the design/spec/schema landed. If you're a fresh (or compacted) context: read this, then `SPEC.md` + `config/schema/*.json`, then start at §4. Supersedes the older `2026-06-13-setup-registration-impl.md` plan (which was drafted against the abandoned `setup`-flags shape — ignore its task-level code).

## 1. Status (what's merged on `master`)

- **#8** design doc (`docs/superpowers/specs/2026-06-13-city-repo-registration-design.md`) — historical; superseded in places by later decisions.
- **#10** `SPEC.md` — the `config` command + topology.
- **#9** `config/schema/city.schema.json` + `cities.schema.json` — the config **shape** source of truth.
- **#11** `SPEC.md` realigned to all post-#9 decisions (keep_worktree, hooks-under-runtime, runtime_overrides, layer model).
- **No implementation yet.** All five impls (`impls/{bash,go,python,java,kotlin}`) still use the *old* config shape (`GORK_CONFIG`, top-level `models`, `ephemeral`/`persistent`, `setup` command). The conformance harness (`conformance/lib/harness.sh`) still emits the old shape.

## 2. Authoritative sources (read in this order)

1. `SPEC.md` — normative contract. Key sections: §2.1 spawn (model resolution, runtime overrides, interpolation, hooks, spawn order), §2.9 `config {city,repo,runtime}`, §3.1 topology, §3.2 prompt composition, §4 MUST/SHOULD inventory.
2. `config/schema/city.schema.json` + `cities.schema.json` — exact config shape (incl. `description`/`examples`/`default`, migration guards on removed keys).
3. This handoff for the PR plan + anchors.

## 3. Settled design recap (the decisions; see SPEC for the binding text)

- **Command surface:** `setup` is replaced by `gork config {city,repo,runtime}` (sub-noun = config layer, positional `<name>` = instance, flags scoped per noun). Top-level set: `{spawn,send,list,kill,close,usage,watch,whoami,config}`.
- **Config topology:** config = `<city-dir>/city.yaml`; resolution `GORK_CITY_FILE` > `GORK_CITY_DIR` > CWD discovery (nearest `city.yaml` at/above `$PWD`) > `<cities-file>` (`${XDG_CONFIG_HOME:-~/.config}/gork/cities.yaml`, env `GORK_CITIES_FILE`) default > XDG fallback (`${XDG_DATA_HOME:-~/.local/share}/gork`). `GORK_CONFIG` **retired**. Every hard-coded path has an env/config override; defaults XDG-aware. **rig ≡ repo**.
- **`config` writes:** create-or-merge (never-delete, idempotent), `.bak` before an existing-file write, schema-validate before write (invalid → exit 2), `--dry-run` prints merged result. Target city for `config repo`/`config runtime`: resolved like spawn, `--city`/`--city-dir` override, **refuse (exit 3) when 2+ cities registered and none pinned**. `config city --no-register` skips the `cities.yaml` write (work-dir-only). Exit 3 also: clobber set `.city` without `--force`; new repo missing `--path`.
- **Models:** per-runtime; `default_model`; reference bare id or `<runtime>:<model>` tuple (runtime part validated; id passed through, no model-unknown). `--bin` defaults to runtime name.
- **`runtime_overrides`:** `.roles.<role>.runtime_overrides` (same shape as a runtime record) overrides any runtime attr for that role; merge = scalars/lists **replace**, maps (`extra_env`) **shallow-merge**. Subsumes per-role model (`runtime_overrides.default_model`) and hooks.
- **`keep_worktree`:** role bool, default false (worktree removed on close/kill); true keeps it. Replaces `ephemeral`+`persistent`.
- **Hooks:** per-runtime `.runtimes.<rt>.pre_spawn_hook` (before `git worktree add`, cwd city-dir, gate) and `pre_runtime_hook` (after worktree add, **before** prompt compose + launch, cwd worktree, can generate layer files). Each string|`{script,args}`, args `${var}`-interpolated. Non-zero exit aborts (exit 4); `pre_runtime_hook` abort removes the worktree. Role-overridable.
- **Spawn order:** resolve vars → `pre_spawn_hook` → worktree add → `pre_runtime_hook` → compose prompt → launch.
- **`${var}` interpolation:** only `extra_args`/`extra_env`/hook args — never prompts. Scalars: `role,slug,session,city,city_dir,repo,repo_path,branch,runtime,model,worktree,mirror,forge_url,first_action,roles_dir` + env keys (incl PATH). `$$`/`$${` escape; unknown → exit 2; `extra_env` acyclic. **No `cwd`** (use `${worktree}`).
- **Layers:** `.layers` = ordered name list. `.layer_files` = array of `{name, path, relative_to?}`; built-ins (user/city/role/repo) resolve by convention (role → `<roles-dir>/<role>/agents.md`, `<roles-dir>` = `--roles-dir` or `<city-dir>/roles`; repo → worktree `AGENTS.md`); `relative_to` bases `worktree|city_dir|role_dir|home|cwd`, required only for a relative `path`.
- **Deferred (NOT in scope):** runtime profiles, role autostart, city-level (non-runtime) hooks, `--default-city`, `setup --no-validate`, registry-default re-pointing.

## 4. Implementation plan — PR sequence

Spec-first is done. Now: **bash is the reference impl** (bring it green first), then port the other four to the frozen conformance. Subagent-driven execution (fresh subagent per task, review between). Each PR is its own branch off `master`; conformance is the lock.

### Plan 1 — bash reference, in three PRs

**PR `bash-topology`** (config resolution + registry + examples + harness):
- `impls/bash/gork`: replace `config_file()` with the resolution chain (`GORK_CITY_FILE` > `GORK_CITY_DIR` > CWD walk-up for `city.yaml` > `cities.yaml` default > XDG fallback); add `cities_file()`, `discover_city_dir()`, `resolve_city_dir()`; add `registry_add()` (append path + default-if-unset) and `config_set()`/`config_backup()` (yq `-i` with `.bak`). Fix spawn's `city_dir=$(resolve_city_dir)`.
- `config/`: restructure `city.example.yaml` to new shape (models→runtime `default_model`, drop `city_dir`, `forge_url` under repos, `keep_worktree` roles, hooks under runtimes); add `cities.example.yaml`; `git rm rig.example.yaml`.
- `conformance/lib/harness.sh`: `render_test_config` → new shape; `harness_up` writes `$GORK_CITY_DIR/city.yaml`, unset `GORK_CONFIG`, set `GORK_CITIES_FILE="$HARNESS_TMP/cities.yaml"`.
- conformance: new `10-resolve` case; keep the full suite green (this is the riskiest step — the harness is shared by all cases).

**PR `bash-config`** (the `config` command, depends on bash-topology):
- Replace `cmd_setup` with `cmd_config` dispatching `city|repo|runtime` (positional `<name>`, scoped flags per §2.9). Create-or-merge via `config_set`; `.bak`; `--dry-run`; target-city resolution + refuse-when-ambiguous (exit 3) + `--city`/`--city-dir` + `--no-register`; `--force` clobber guard; `--path` required for new repo; `--bin` defaults to name; mirror setup on `config repo`.
- `validate_config()`: `python3` + `jsonschema` (or `check-jsonschema`), gated, skip-with-WARN; embed `config/schema/*.json` (ships beside the script via the `config/` symlink). Validate merged config before write.
- Top-level usage + dispatch: `setup` → `config`.
- conformance: rework `43-setup`→config bootstrap, add `44-config-register` (merge/never-delete/.bak/idempotent/default/ambiguity/--no-register), add `45-config-schema` (valid setup output validates; malformed → exit 2; gated).

**PR `bash-spawn`** (spawn-time behavior, depends on bash-topology):
- Model resolution: `runtime:id` tuple + `runtime_overrides.default_model` + runtime `default_model`; drop model-unknown exit-2.
- `interp()` `${var}` routine (no cwd; unknown→exit2; `$$`/`$${`); build `CTX` in spawn before hooks/compose.
- `extra_args`/`extra_env` interpolated (adapters + env build, precedence `.env` < `extra_env` < `--env`).
- `runtime_overrides` merge (effective runtime = runtime ⊕ role overrides; scalars/lists replace, maps merge).
- Two hooks (`pre_spawn_hook` pre-worktree; `pre_runtime_hook` post-worktree **before compose**); per-runtime + overridable; abort/cleanup per §2.1.
- Layer resolution: `.layer_files` array `{name,path,relative_to}` + `role_dir`/bases; role layer `<roles-dir>/<role>`.
- `keep_worktree` in close/kill + watch `--reap`.
- Help text (per-command) updated.
- conformance: extend `25-spawn-hook` (two hooks, pre_runtime before compose, interpolation), add `46-model`, `47-extra`, update `30-help`.

### Plans 2–5 — port go / python / java / kotlin

Each ports the bash reference to the **frozen** conformance (no new cases). Per-impl schema-validator backend (the binaries stay self-contained):
- **go:** `github.com/santhosh-tekuri/jsonschema/v5` (pure-Go).
- **java/kotlin (native-image):** `com.networknt:json-schema-validator` (+ GraalVM reflection/resource config).
- **python:** `import jsonschema`; the PyInstaller frozen binary bundles it (datas for `jsonschema_specifications`).
- **bash:** `python3`+`jsonschema` (or `check-jsonschema`), gated/skip-WARN.

## 5. Conventions

- Branch per PR off `master`; PRs via `~/git/infra-plan/scripts/gitbucket-create-pr.sh --title … --body …` (GitBucket; needs a git checkout). Leave unmerged for meatbag review unless told otherwise.
- Conformance run: `conformance/run.sh impls/bash/gork` (confirm exact single-case invocation by reading `conformance/run.sh`). Conformance asserts on **parsed values**, not formatting.
- Commit trailer: `Co-Authored-By: Claude Opus 4.8 (1M context) <noreply@anthropic.com>`.
- TDD: write/extend the conformance case first, watch it fail, implement, green, commit.

## 6. Key code anchors (bash reference, `impls/bash/gork` — approximate, re-grep)

config helpers `~34–55`; prompt layers (`layer_path`/`layers_for`/`compose_prompt`) `~164–212`; claude adapter `cc_build_argv` `~250–261`; spawn `cmd_spawn` `~400–534` (arg-parse, resolve, dry-run `~457`, pre-spawn hook `~477`, worktree `~485`, compose `~495`, env build `~497–506`, launch `~508–522`); `cmd_setup` `~795–834`; help `~836–980`; dispatch `~982+`. Harness: `conformance/lib/harness.sh`; cases: `conformance/cases/`.

## 7. Migration gotcha

The schema **rejects** old keys (`models`, `city_dir`, top-level `pre_spawn_hook`/`pre_runtime_hook`, role `ephemeral`/`persistent`/`model`). Any test/example config must use the new shape or schema validation (and `45-config-schema`) will fail — which is intended.
