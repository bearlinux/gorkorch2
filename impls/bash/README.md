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

The binary is the dispatcher `bin/gork`. To let all three bake-off impls coexist
on one box, install it under a language-suffixed name and symlink it to `gork`
for use:

```bash
ln -s "$PWD/impls/bash/bin/gork" ~/.local/bin/gork-bash
ln -sf ~/.local/bin/gork-bash ~/.local/bin/gork   # the active impl
```

`bin/gork` resolves through symlinks, so `lib/` is always found relative to the
real script.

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
no live model. 13 cases / ~80 assertions cover every command, exit code, and
adapter.

Real-model smoke (manual, spawns a live runtime — billed):

```bash
GORK_CONFIG=~/.config/gork/city.yaml conformance/smoke-real.sh --runtime claude-code
```

## Scorecard (bash, measured 2026-06-12)

| Metric | Value |
|---|---|
| Impl LOC | 765 (full surface) |
| Conformance LOC | 405 (shared, language-neutral) |
| Cold start, `gork list` p50 | ~4.7 ms |
| Deploy artifact | the source tree; needs `bash≥4 git tmux yq jq` present |

## Findings

- **macOS bash 3.2.** macOS ships bash 3.2 (no `declare -A`); `bin/gork` hard-fails
  with an actionable message (`brew install bash`). This is the predicted
  friction point for the scripting baseline.
- **`set -e` foot-guns.** Three real bugs during the build were `set -e`
  interacting with `[[ ]] && cmd` returning nonzero and `git`/`grep` exit codes
  leaking — exactly the robustness tax the bake-off is meant to surface. Each was
  caught by the conformance suite, not by eye.
