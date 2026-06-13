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

The whole implementation is a **single script**, `impls/bash/gork` (756 lines).
To let all three bake-off impls coexist on one box, symlink it under a
language-suffixed name and point `gork` at the active one:

```bash
ln -s "$PWD/impls/bash/gork" ~/.local/bin/gork-bash
ln -sf ~/.local/bin/gork-bash ~/.local/bin/gork   # the active impl
```

`gork` resolves through symlinks, so its `config/` dir is found relative to the
real script regardless of how it's linked onto PATH.

## Configure

Copy `config/city.example.yaml` to `$GORK_CONFIG` (default `~/.config/gork/city.yaml`)
and edit. All deployment identity lives there; the code carries none. Run
`gork setup` to provision the city dir and repo mirror.

## Commands

`spawn · send · list · kill · close · usage · watch · whoami · setup` — see
`SPEC.md` for the contract. Exit codes are the machine interface (`0` ok, `2`
generic, `3` precondition refused, `4` not found, `5` worktree drift).

## Test

```bash
bash conformance/run.sh                 # deterministic suite (stub runtime)
bash conformance/run.sh /path/to/gork   # point at any impl (Go/Java reuse this)
```

The suite stands up a private-socket tmux server + a throwaway git repo and
drives the real worktree+tmux lifecycle against a **stub runtime**, so it needs
no live model. 22 cases cover every command, exit code, adapter, the `-h`/`--help`
facility, and the closed MUST/SHOULD gaps (hook, env precedence, config runtime,
reap, mem-cap, etc.).

Real-model smoke (manual, spawns a live runtime — billed):

```bash
GORK_CONFIG=~/.config/gork/city.yaml conformance/smoke-real.sh --runtime claude-code
```

## Scorecard (bash, full surface + all gaps closed; measured 2026-06-13)

| Metric | Value |
|---|---|
| Impl LOC | 991 (full surface + gaps + help, **single file**) |
| Conformance LOC | ~490 (shared, language-neutral) |
| Cold start, `gork list` p50 | ~4.7 ms |
| Deploy artifact | one script; needs `bash≥4 git tmux yq jq` present |

Very dense for a shell impl — 991 lines for the full 9-command + 3-adapter
surface (vs Go's 1633, Java's 1365), though **Kotlin (937) edges it** for the
overall conciseness crown.

## Findings

- **macOS bash 3.2.** macOS ships bash 3.2 (no `declare -A`); `gork` hard-fails
  with an actionable message (`brew install bash`). This is the predicted
  friction point for the scripting baseline.
- **`set -e` foot-guns.** Three real bugs during the build were `set -e`
  interacting with `[[ ]] && cmd` returning nonzero and `git`/`grep` exit codes
  leaking — exactly the robustness tax the bake-off is meant to surface. Each was
  caught by the conformance suite, not by eye.
