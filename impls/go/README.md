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
bash conformance/run.sh "$PWD/impls/go/gork"        # full suite 27/27
```

