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

