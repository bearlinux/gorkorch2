# gork-go

The **Go** implementation of `gork` — the bake-off's minimal-toolchain contender.
**Full spec surface**: all nine commands
(`spawn send list kill close usage watch whoami setup`) and all three runtime
adapters (claude-code, cursor, opencode).

## Dependencies

- Build: Go 1.25, `gopkg.in/yaml.v3` (fetched at build time; the binary embeds it).
- Runtime on the target: **nothing** beyond `git` + `tmux`. No language runtime, no
  registry fetch. (`jq` only for the conformance assertions.)

## Dependencies — confirm you're current

```bash
bash impls/go/deps.sh check     # go list -m -u all; a [v..] bracket = newer exists
bash impls/go/deps.sh update    # go get -u ./... && go mod tidy
```
`yaml.v3 v3.0.1` is current (no bracket). A bracketed `check.v1` may appear — it's
a transitive *test-only* dep of yaml.v3, not compiled into `gork`.

## Build & test

```bash
go build -C impls/go -o gork .                      # native binary (Go has no separate native step)
bash conformance/run.sh "$PWD/impls/go/gork"        # full suite 13/13
```

## Three-way scorecard (measured 2026-06-13)

| Metric | bash (full) | **go (full)** | java (full, native) |
|---|---|---|---|
| Deploy artifact | source tree | **3.96 MB binary** | 15.3 MB binary |
| Runtime deps (beyond git/tmux) | `yq`, `bash≥4` | **none** | none |
| Cold start, `gork list` p50 | ~4.7 ms | **~3.8 ms** | ~3.7 ms |
| LOC | 765 | 1319 | ~1150 |
| Build | none | **`go build` (fast)** | native-image (~23 s) |
| Conformance | 13/13 | 13/13 | 13/13 |

### Why Go is the production recommendation

- **Smallest self-contained binary** (3.96 MB) needing nothing but git/tmux — the
  cleanest deploy of the three.
- **Fastest, simplest build** — `go build`, no native-image step, no jar fetch.
- **Startup ties the field** (~3.8 ms) and exit codes are a typed `*exitErr` (the
  `set -e` foot-guns that bit bash can't occur).
- More verbose than bash per feature (1319 vs 765 LOC) — the one axis bash wins —
  but the robustness and deploy story more than compensate.
