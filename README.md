# gorkorch2

A daemon-free CLI — `gork` — that spawns and coordinates LLM coding agents.
Each agent is **one git worktree + one tmux window + one runtime session**,
created by a single `gork spawn <role> <slug>`. No server, no scheduler: the
orchestration is plain processes, git, and tmux.

The same contract is implemented **five times** — in Bash, Go, Python, Java, and
Kotlin — and all five are held to one shared [conformance suite](conformance/).
The Bash impl is the reference/oracle; the others are ports verified against it.

## How it works

- **City** — the fleet config (`<city-dir>/city.yaml`): the roles that exist, the
  runtimes that drive them, the repos they work in, and the prompt-layer order.
  Located by a resolution chain (`GORK_CITY_FILE` > `GORK_CITY_DIR` > CWD
  discovery > a host registry default > XDG fallback); a host-level
  `cities.yaml` registers the cities on the box.
- **Rig ≡ repo** — a `repos.<name>` record (path, default branch, forge URL).
  Agents run in detached worktrees off a city-dir mirror, never the main checkout.
- **Roles** — `polecat`, `reviewer`, `mayor`, `crew`, `deacon`, `decomposer`,
  `refinery` (shipped examples). Each is a prompt (`roles/<role>/agents.md`) plus
  config (which runtime, whether to keep its worktree, runtime overrides).
- **Prompt layers** — the system prompt is a plain concatenation of selected
  layers: `user → city → role → repo` (the repo layer is the worktree's
  `AGENTS.md`, so it versions with the branch). No templating.
- **Runtimes** — `claude-code`, `cursor`, `opencode` adapters; per-runtime
  `extra_args`/`extra_env`, model defaults, and two hook points
  (`pre_spawn_hook`, `pre_runtime_hook`), all role-overridable.

The full normative contract is [`SPEC.md`](SPEC.md).

## The five implementations

All pass the full conformance suite (27/27). Pick by deploy constraints — they
are behaviourally identical.

| Impl | Toolchain | Artifact | Runtime deps¹ | LOC | Conformance |
|---|---|---|---|---|---|
| **go** | Go 1.25 | 5.4 MB static binary | none | 2775 | 27/27 |
| **bash** | Bash ≥ 4 | the script | `yq` (+ `python3`+`jsonschema` for config validation, else skipped) | 1419 | 27/27 |
| **python** | Python 3.11+ | source, or 11 MB frozen | `python3`+`PyYAML`+`jsonschema` (source) / none (frozen) | 1738 | 27/27 |
| **java** | GraalVM 25 | 24 MB native binary | none | 2270 | 27/27 |
| **kotlin** | GraalVM 25 + `kotlinc` | 25 MB native binary | none | 1606 | 27/27 |

¹ Beyond `git` + `tmux`, which every impl needs. `jq` is used only by the
conformance harness, not at runtime.

- **go** — recommended for deployment: smallest self-contained binary, fastest
  and simplest build (`go build`, no native-image step), single toolchain.
- **bash** — the reference/oracle; zero build, but needs `yq` on the target.
- **kotlin** — the most concise source (1606 LOC) for the identical surface.
- **python** — lowest friction on a dev box (the source form often needs no
  build); slowest cold start.
- **java** — JVM parity with a single toolchain (no `kotlinc`).

## Quick start

```bash
# build the recommended impl and put it on PATH
bash impls/go/build.sh
ln -s "$PWD/impls/go/gork" ~/.local/bin/gork

# create a city, register a repo, then spawn an agent
gork config city mycity --city-dir ~/git/mycity --default-runtime claude-code
gork config repo myrepo --path ~/git/myrepo --default
gork spawn polecat fix-123
```

`gork spawn --dry-run` prints the full plan (resolved repo/branch/runtime/model,
hooks, and each prompt layer) without touching anything. See `gork -h` and
`gork <command> -h` for the per-command contract.

## Repository layout

```
SPEC.md                 normative contract (the source of truth)
config/                 shared, symlinked into every impl
  city.example.yaml     example city config
  cities.example.yaml   example host registry
  roles/<role>/agents.md   shipped role prompts
  schema/*.json         draft-07 JSON Schemas for city.yaml + cities.yaml
conformance/            the cross-impl lock (cases/, lib/, run.sh, stub-runtime/)
impls/{bash,go,python,java,kotlin}/   the five implementations
docs/superpowers/specs/  design docs (historical)
```

## Testing

The conformance suite stands up a private-socket tmux server, a throwaway git
repo, and a **stub runtime**, then drives the real worktree+tmux lifecycle — so
it needs no live model and is fully deterministic.

```bash
bash conformance/run.sh "$PWD/impls/go/gork"   # any impl; ABSOLUTE path
```

Pass an absolute path to the binary — a relative path would dangle in the
harness's throwaway PATH and silently fall back to a system-installed `gork`.

## Contributing

The conformance suite is the contract. See [`CONTRIBUTING.md`](CONTRIBUTING.md)
for the spec-first → conformance → bash-reference → port workflow.
