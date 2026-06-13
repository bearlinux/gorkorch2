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

bash conformance/run.sh "$PWD/impls/java/gork"      # native, full suite 13/13
bash conformance/run.sh "$PWD/impls/java/gork-jvm"  # JVM launcher, 13/13
```

## Three-way scorecard (measured 2026-06-13)

| Metric | bash (full) | go (full) | **java (full, native)** |
|---|---|---|---|
| Deploy artifact | source tree | ~3.9 MB binary | **15.3 MB** binary |
| Runtime deps (beyond git/tmux) | `yq`, `bash≥4` | none | none |
| Cold start, `gork list` p50 | ~4.7 ms | ~3.8 ms | **~3.7 ms** |
| Build | none | `go build` (fast) | `javac` + native-image (**~23 s**) |
| Conformance | 13/13 | 13/13 | 13/13 (native **and** JVM) |

### What the JVM contender proved

- **Startup parity with Go** (~3.7 ms) — the "JVM can't do fast CLIs" objection is
  dead for native-image. Costs vs Go: build time (~23 s) and binary size (~4× Go).
- **Embedding SnakeYAML under native-image needed zero reflection config** — the
  `Yaml().load()` → `Map`/`List` path is reachability-clean with `--no-fallback`.
  So the JVM ships a truly self-contained binary, no `yq` at runtime.
- **No reflection anywhere** ⇒ the native build is config-free; adapters are
  instantiated by a `switch` (no service-loader/reflection), regex/ProcessBuilder
  are native-friendly.
