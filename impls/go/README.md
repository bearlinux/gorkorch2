# gork-go

The **Go** implementation of `gork` — the bake-off's compiled-binary contender.
Scope is the **§4.1 vertical**: `spawn`, `list`, `send`, `close`, `whoami`
against the `claude-code` runtime. (Deferred: `kill watch usage setup`,
cursor/opencode — they add no new language signal at the vertical level.)

## Dependencies

- Build: Go 1.25, `gopkg.in/yaml.v3` (fetched at build time; the binary is hermetic)
- Runtime on the target: **nothing** beyond `git` + `tmux` (and `jq` only for the
  conformance assertions). No language runtime, no registry fetch.

## Build & install

```bash
cd impls/go && go build -o gork .          # hermetic static binary
ln -s "$PWD/gork" ~/.local/bin/gork-go     # coexists with gork-bash
```

The binary reads the **same** contract as every impl: env vars (`GORK_CONFIG`,
`GORK_CITY`, `GORK_CITY_DIR`, `GORK_TMUX_SOCKET`, `GORK_AUTOACCEPT_TIMEOUT`), the
same YAML config, the same `{session,windows[]}` JSON, the same exit codes.

## Test

It passes the **same** language-neutral conformance suite as bash, restricted to
the vertical subset:

```bash
go build -C impls/go -o gork .
bash conformance/run.sh "$PWD/impls/go/gork" "00 11 12 23 24 31 32"   # 7/7
```

## Scorecard (go, measured 2026-06-13)

| Metric | Value | vs bash |
|---|---|---|
| Deploy artifact | single hermetic binary, **3.86 MB** | bash ships source needing `bash≥4 yq` present |
| Cold start, `gork list` p50 | **~3.8 ms** | bash ~4.7 ms |
| LOC (vertical: 5 cmds + claude adapter) | **950** | bash 765 for the *full* 9-cmd surface |
| Runtime deps on target | git, tmux (jq for tests) | git, tmux, **yq** (config), bash≥4 |

Notes for the cross-language comparison:
- **Deploy:** Go wins cleanly — one `scp`-able binary, nothing assumed on the box
  but git/tmux. Bash needs `bash≥4` (macOS 3.2 gap) + `yq`.
- **Velocity tax:** Go is more verbose per feature (explicit error returns, no
  shell-out terseness), but the `set -e` foot-guns that bit bash three times
  simply don't exist — exit codes are an explicit `*exitErr` type.
- **Same harness:** zero Go-specific test code; the bash-era `conformance/run.sh`
  validated the Go binary unchanged, which is the whole point of the hedge.
