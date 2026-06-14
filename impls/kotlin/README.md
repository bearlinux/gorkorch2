# gork-kotlin

The **Kotlin / GraalVM native-image** implementation of `gork` — the second JVM
contender, added to test Kotlin-vs-Java for this workload. **Full spec surface**:
all nine commands and all three runtime adapters.

## Dependencies

- **Build:** GraalVM JDK 25 (`native-image`) + the Kotlin compiler `kotlinc`
  (fetched to `~/apps/kotlinc` by `deps.sh`; override with `KOTLIN_HOME`).
  **No Gradle/Maven.** Libraries are jars on the classpath: SnakeYAML (YAML
  read/write) and `com.networknt:json-schema-validator` (draft-07 validation of
  merged `config` writes) plus its runtime deps (jackson-{databind,core,
  annotations}, slf4j-api, com.ethlo.time:itu).
- **Runtime on the target:** `git`, `tmux`. The native binary embeds the YAML +
  schema-validation stack and the Kotlin stdlib, so there's **no runtime `yq`**
  dependency (parity with Go/Java). The embedded validator means `config` writes
  are always schema-checked (invalid → exit 2; no skip-with-WARN gate).

## Dependencies — confirm you're current

```bash
bash impls/kotlin/deps.sh check   # all jars + kotlin vs latest upstream
bash impls/kotlin/deps.sh fetch   # jars (sha1-verified) + kotlinc dist
```
Pinned: `snakeyaml 2.6`, `json-schema-validator 1.5.8`, `jackson 2.18.3`,
`slf4j-api 2.0.17`, `itu 1.10.3`, `kotlin 2.4.0`.

## Build & test

```bash
bash impls/kotlin/deps.sh fetch         # once (jars + kotlinc)
bash impls/kotlin/build.sh classes      # kotlinc -> classes/ (dev, fast)
bash impls/kotlin/build.sh native       # kotlinc + native-image -> ./gork (~30s)

# Use an ABSOLUTE path to the binary (a relative path falls back to a system gork).
bash conformance/run.sh "$PWD/impls/kotlin/gork"      # native, full suite 27/27
bash conformance/run.sh "$PWD/impls/kotlin/gork-jvm"  # JVM launcher, 27/27
```

## Five-way scorecard (full surface + all gaps closed; measured 2026-06-13)

| Metric | bash | go | java (native) | **kotlin (native)** | python |
|---|---|---|---|---|---|
| Deploy artifact | source | 3.96 MB | ~15 MB | **~15.7 MB** | 8.5 MB frozen / source |
| Runtime deps (beyond git/tmux) | `yq`,`bash≥4` | none | none | **none** | none (frozen) / py3+PyYAML |
| Cold start `gork list` p50 | ~4.7 ms | ~3.8 ms | ~3.7 ms | **~3.7 ms** | ~32/74 ms |
| LOC (9 cmds + 3 adapters + gaps + help) | 991 | 1633 | 1365 | **937** | 1032 |
| Build | none | ~2.2 s cold / 30 ms inc | native ~23–35 s | native ~28–30 s / classes ~4.8 s | none / ~5 s frozen |
| Toolchain | — | go | GraalVM | GraalVM **+ kotlinc** | python (+ pyinstaller) |
| Conformance | 27/27 | 27/27 | 27/27 | 27/27 | 27/27 |

### What the Kotlin contender showed

- **Most concise of all five — 937 LOC**, fewer than even bash (991) and well under
  two-thirds of Go (1633), for the identical surface. Null-safety, `object` singletons,
  `when` expressions, string templates, and top-level functions do real work. This
  vindicates the early "Kotlin is terser than Java" claim: **937 vs 1365** (~30%
  less code than the Java port) — and the *delta* of the 9 gap features echoed it
  (63 vs 102 insertions, ~38% less).
- **Same runtime profile as Java** — fast startup, self-contained binary; the
  YAML + json-schema-validator stack embeds with `--no-fallback` and no hand-written
  native-image reflection config (only `--initialize-at-build-time=org.slf4j`).
- **Costs vs Java:** a second toolchain (`kotlinc`, ~70 MB) on top of GraalVM, and
  the slowest native build (~28 s, two steps: kotlinc then native-image).

### Bearing on the bake-off

Doesn't change the production pick (**Go** still wins deploy size, build speed, and
single-toolchain simplicity). But among JVM options it sharpens the earlier
Java-vs-Kotlin call: Java was chosen for single-toolchain simplicity; Kotlin buys
~40% less code at the cost of the extra compiler and slower builds, with identical
runtime characteristics.
