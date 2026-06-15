# gork-bash

The **Bash** implementation of `gork` (the gorkorch2 `<cli>`) — the bake-off's
reference/oracle impl. Covers the **full** spec surface: all nine commands and
all three runtime adapters.

## Dependencies

OS-package-manager CLIs only — **no** language-registry fetches:

- `bash` **≥ 4** (macOS ships 3.2; see *Findings*)
- `git`, `tmux` (hard deps of the whole design)
- `yq` (mikefarah v4) for YAML config, `jq` for the conformance assertions

## Install

The whole implementation is a **single script**, `impls/bash/gork` (~1400 lines).
To let all five impls coexist on one box, symlink it under a
language-suffixed name and point `gork` at the active one:

```bash
ln -s "$PWD/impls/bash/gork" ~/.local/bin/gork-bash
ln -sf ~/.local/bin/gork-bash ~/.local/bin/gork   # the active impl
```

`gork` resolves through symlinks, so its `config/` dir is found relative to the
real script regardless of how it's linked onto PATH.

## Configure

Create a city with `gork config city <name>` — it provisions the city dir,
deploys the example config + role prompts, and registers it. Add repos and
runtimes with `gork config repo` / `gork config runtime`. The active config is
`<city-dir>/city.yaml`, resolved via `GORK_CITY_FILE` > `GORK_CITY_DIR` > CWD
discovery > the `cities.yaml` registry default > XDG fallback (the legacy
`GORK_CONFIG` is retired). All deployment identity lives in config; the code
carries none.

## Commands

`spawn · send · list · kill · close · usage · watch · whoami · config` — see
`SPEC.md` for the contract. Exit codes are the machine interface (`0` ok, `2`
generic, `3` precondition refused, `4` not found, `5` worktree drift).

## Test

```bash
bash conformance/run.sh                 # deterministic suite (stub runtime)
bash conformance/run.sh /path/to/gork   # point at any impl (Go/Java reuse this)
```

The suite stands up a private-socket tmux server + a throwaway git repo and
drives the real worktree+tmux lifecycle against a **stub runtime**, so it needs
no live model. 27 cases cover every command, exit code, adapter, the `-h`/`--help`
facility, config resolution + the `config` command, hooks, model resolution,
`${var}` interpolation, env precedence, reap, mem-cap, etc.

Real-model smoke (manual, spawns a live runtime — billed):

```bash
GORK_CITY_DIR=~/.local/share/gork/mycity conformance/smoke-real.sh --runtime claude-code
```

## Findings

- **macOS bash 3.2.** macOS ships bash 3.2 (no `declare -A`); `gork` hard-fails
  with an actionable message (`brew install bash`). This is the predicted
  friction point for the scripting baseline.
- **`set -e` foot-guns.** Three real bugs during the build were `set -e`
  interacting with `[[ ]] && cmd` returning nonzero and `git`/`grep` exit codes
  leaking — exactly the robustness tax the bake-off is meant to surface. Each was
  caught by the conformance suite, not by eye.
