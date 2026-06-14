# gork-go

The **Go** implementation of `gork` — the bake-off's minimal-toolchain contender.
**Full spec surface**: all nine commands
(`spawn send list kill close usage watch whoami config`) and all three runtime
adapters (claude-code, cursor, opencode).

## Dependencies

- Build: Go 1.25, `gopkg.in/yaml.v3` + `github.com/santhosh-tekuri/jsonschema/v5`
  (fetched at build time; the binary embeds them and the config schemas).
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
bash impls/go/build.sh                              # materializes embedded config (//go:embed), then go build -> ./gork
bash conformance/run.sh "$PWD/impls/go/gork"        # full suite 22/22
```

## Five-way scorecard (full surface + all gaps closed; measured 2026-06-13)

| Metric | bash | **go** | java (native) | kotlin (native) | python |
|---|---|---|---|---|---|
| Deploy artifact | source | **3.96 MB** | ~15 MB | ~15.7 MB | 8.5 MB frozen / source |
| Runtime deps (beyond git/tmux) | `yq`,`bash≥4` | **none** | none | none | none (frozen) / py3+PyYAML |
| Cold start, `gork list` p50 | ~4.7 ms | **~3.8 ms** | ~3.7 ms | ~3.7 ms | ~32/74 ms |
| LOC (9 cmds + 3 adapters + gaps + help) | 991 | **1633** | 1365 | 937 | 1032 |
| Build | none | **`go build` (~2.2 s)** | native ~23–35 s | native ~28–30 s | none / ~5 s frozen |
| Conformance | 22/22 | 22/22 | 22/22 | 22/22 | 22/22 |

### Why Go is the production recommendation

- **Smallest self-contained binary** (3.96 MB) needing nothing but git/tmux — the
  cleanest deploy of the five.
- **Fastest, simplest build** — `go build`, no native-image step, no jar fetch.
- **Startup ties the fastest** (~3.8 ms) and exit codes are a typed `*exitErr` (the
  `set -e` foot-guns that bit bash can't occur).
- Most verbose of the five (1633 LOC vs Kotlin's 937) — the one axis it loses —
  but the deploy/build/toolchain story more than compensates.
