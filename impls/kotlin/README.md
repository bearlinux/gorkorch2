# gork-kotlin

The **Kotlin / GraalVM native-image** implementation of `gork` — the second JVM
contender, added to test Kotlin-vs-Java for this workload. **Full spec surface**:
all nine commands and all three runtime adapters.

## Dependencies

- **Build:** GraalVM JDK 25 (`native-image`) + the Kotlin compiler `kotlinc`
  (fetched to `~/apps/kotlinc` by `deps.sh`; override with `KOTLIN_HOME`).
  **No Gradle/Maven.** The one library (SnakeYAML) is a jar on the classpath.
- **Runtime on the target:** `git`, `tmux`. The native binary embeds SnakeYAML +
  the Kotlin stdlib, so there's **no runtime `yq`** dependency (parity with Go/Java).

## Dependencies — confirm you're current

```bash
bash impls/kotlin/deps.sh check   # snakeyaml + kotlin vs latest upstream
bash impls/kotlin/deps.sh fetch   # snakeyaml jar (sha1-verified) + kotlinc dist
```
Currently `snakeyaml 2.6` and `kotlin 2.4.0`, both latest.

## Build & test

```bash
bash impls/kotlin/deps.sh fetch         # once (jar + kotlinc)
bash impls/kotlin/build.sh classes      # kotlinc -> classes/ (dev, ~4.8s)
bash impls/kotlin/build.sh native       # kotlinc + native-image -> ./gork (~28s)

bash conformance/run.sh "$PWD/impls/kotlin/gork"      # native, full suite 13/13
bash conformance/run.sh "$PWD/impls/kotlin/gork-jvm"  # JVM launcher, 13/13
```

## Four-way scorecard (measured 2026-06-13)

| Metric | bash | go | java (native) | **kotlin (native)** |
|---|---|---|---|---|
| Deploy artifact | source | 3.96 MB | 15.3 MB | **15.75 MB** |
| Runtime deps (beyond git/tmux) | `yq`,`bash≥4` | none | none | none |
| Cold start `gork list` p50 | ~4.7 ms | ~3.8 ms | ~3.7 ms | **~3.7 ms** |
| LOC (full: 9 cmds + 3 adapters) | 756 | 1319 | ~1130 | **692** |
| Build | none | ~2.2 s cold / 30 ms inc | native ~23 s | native ~28 s / classes ~4.8 s |
| Toolchain | — | go | GraalVM | GraalVM **+ kotlinc** |
| Conformance | 13/13 | 13/13 | 13/13 | 13/13 |

### What the Kotlin contender showed

- **Most concise of all four — 692 LOC**, fewer than even bash (756) and ~half of
  Go (1319), for the identical surface. Null-safety, `object` singletons, `when`
  expressions, string templates, and top-level functions do real work. This
  vindicates the early "Kotlin is terser than Java" claim: **692 vs ~1130** (~40%
  less code than the Java port).
- **Same runtime profile as Java** — ~3.7 ms startup, self-contained ~15.7 MB
  binary, SnakeYAML embedded with zero native-image reflection config.
- **Costs vs Java:** a second toolchain (`kotlinc`, ~70 MB) on top of GraalVM, and
  the slowest native build (~28 s, two steps: kotlinc then native-image).

### Bearing on the bake-off

Doesn't change the production pick (**Go** still wins deploy size, build speed, and
single-toolchain simplicity). But among JVM options it sharpens the earlier
Java-vs-Kotlin call: Java was chosen for single-toolchain simplicity; Kotlin buys
~40% less code at the cost of the extra compiler and slower builds, with identical
runtime characteristics.
