# gork-java

The **Java 25 / GraalVM native-image** implementation of `gork` — the bake-off's
JVM contender. **Full spec surface**: all nine commands
(`spawn send list kill close usage watch whoami setup`) and all three runtime
adapters (claude-code, cursor, opencode).

## Dependencies

- **Build:** GraalVM JDK 25 (`javac` + `native-image`) at `~/apps/graalvm-jdk-25.0.3+9.1`
  (override with `GRAALVM_HOME`). **No Maven/Gradle.** The one library
  (SnakeYAML) is a jar on the classpath, managed by `deps.sh`.
- **Runtime on the target:** `git`, `tmux`. The native binary embeds SnakeYAML, so
  there is **no runtime `yq` dependency** (parity with Go's embedded yaml.v3).
  `jq` is only used by the conformance assertions.

## Dependencies — confirm you're current

```bash
bash impls/java/deps.sh check    # OK/STALE vs Maven Central latest
bash impls/java/deps.sh fetch    # download pinned jars into lib/ (sha1-verified)
```
Versions are pinned in `deps.sh`; bump the pin and re-run `fetch`. (Currently
`org.yaml:snakeyaml 2.6`.)

## Build & test

```bash
bash impls/java/deps.sh fetch          # once
bash impls/java/build.sh classes       # fast: javac -> classes/ (dev)
bash impls/java/build.sh native        # javac + native-image -> ./gork (~23s)

bash conformance/run.sh "$PWD/impls/java/gork"      # native, full suite 22/22
bash conformance/run.sh "$PWD/impls/java/gork-jvm"  # JVM launcher, 22/22
```

## Five-way scorecard (full surface + all gaps closed; measured 2026-06-13)

| Metric | bash | go | **java (native)** | kotlin (native) | python |
|---|---|---|---|---|---|
| Deploy artifact | source | 3.96 MB | **~15 MB** | ~15.7 MB | 8.5 MB frozen / source |
| Runtime deps (beyond git/tmux) | `yq`,`bash≥4` | none | **none** | none | none (frozen) / py3+PyYAML |
| Cold start, `gork list` p50 | ~4.7 ms | ~3.8 ms | **~3.7 ms** | ~3.7 ms | ~32/74 ms |
| LOC (9 cmds + 3 adapters + gaps + help) | 991 | 1633 | **1365** | 937 | 1032 |
| Build | none | `go build` (~2.2 s) | **`javac`+native-image (~23–35 s)** | native ~28–30 s | none / ~5 s frozen |
| Conformance | 22/22 | 22/22 | 22/22 (native+JVM) | 22/22 | 22/22 |

### What the JVM contender proved

- **Startup parity with Go** (~3.7 ms) — the "JVM can't do fast CLIs" objection is
  dead for native-image. Costs vs Go: build time (~23 s) and binary size (~4× Go).
- **Embedding SnakeYAML under native-image needed zero reflection config** — the
  `Yaml().load()` → `Map`/`List` path is reachability-clean with `--no-fallback`.
  So the JVM ships a truly self-contained binary, no `yq` at runtime.
- **No reflection anywhere** ⇒ the native build is config-free; adapters are
  instantiated by a `switch` (no service-loader/reflection), regex/ProcessBuilder
  are native-friendly.
