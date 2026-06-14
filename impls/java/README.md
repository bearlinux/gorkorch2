# gork-java

The **Java 25 / GraalVM native-image** implementation of `gork` — the bake-off's
JVM contender. **Full spec surface**: all nine commands
(`spawn send list kill close usage watch whoami config`) and all three runtime
adapters (claude-code, cursor, opencode).

## Dependencies

- **Build:** GraalVM JDK 25 (`javac` + `native-image`) at `~/apps/graalvm-jdk-25.0.3+9.1`
  (override with `GRAALVM_HOME`). **No Maven/Gradle.** Libraries are jars on the
  classpath, managed by `deps.sh`:
  - **SnakeYAML** — config read + emit (no runtime `yq`).
  - **com.networknt:json-schema-validator** (draft-07) + **Jackson** (its parse
    backend) + **slf4j-api** — `config`-write schema validation. We pin networknt
    1.5.x (classic Jackson 2.x namespace; native-image friendly) and OMIT its
    optional `graalvm.js`/`joni`/`itu` deps — they back JS-format and ECMA-regex
    features the city schema never exercises. networknt ships its own
    `META-INF/native-image` config, so the native build needs no extra reflect
    config; slf4j uses its built-in no-op provider (no logging backend).
- **Runtime on the target:** `git`, `tmux`. The native binary embeds the schemas
  + validator, so there is **no runtime `yq` dependency**. `jq` is only used by
  the conformance assertions.

## Dependencies — confirm you're current

```bash
bash impls/java/deps.sh check    # OK/STALE vs Maven Central latest
bash impls/java/deps.sh fetch    # download pinned jars into lib/ (sha1-verified)
```
Versions are pinned in `deps.sh`; bump the pin and re-run `fetch`.

## Build & test

```bash
bash impls/java/deps.sh fetch          # once
bash impls/java/build.sh classes       # fast: javac -> classes/ (dev)
bash impls/java/build.sh native        # javac + native-image -> ./gork (~30s)

bash conformance/run.sh "$PWD/impls/java/gork"      # native, full suite 27/27
bash conformance/run.sh "$PWD/impls/java/gork-jvm"  # JVM launcher, 27/27
```
(Use an ABSOLUTE path to the binary — a relative path silently falls back to a
system-installed `gork`.)

## Config topology (SPEC §3.1)

The active config is `<city-dir>/city.yaml`, resolved first-hit-wins:
`GORK_CITY_FILE` > `GORK_CITY_DIR` > CWD discovery (nearest `city.yaml` at/above
`$PWD`) > the `<cities-file>` default (`GORK_CITIES_FILE`, else
`${XDG_CONFIG_HOME:-~/.config}/gork/cities.yaml`, key `.default`) > the XDG
fallback `${XDG_DATA_HOME:-~/.local/share}/gork`. `gork config city|repo|runtime`
creates/merges this config (never-delete, schema-validated before write).

### Native-image notes

- **SnakeYAML** under native-image needs zero reflection config — the
  `Yaml().load()` → `Map`/`List` path (and the block-style dump) is
  reachability-clean with `--no-fallback`.
- **Jackson** is used only via `readTree`/`JsonNode` (tree model, no POJO data
  binding), so no Jackson reflect config is required.
- **networknt** ships its own `META-INF/native-image` resource/reflect config
  (covering its bundled draft metadata); it is picked up automatically from the
  classpath. No `native-config/` dir is needed.
- Adapters are instantiated by a `switch` (no service-loader/reflection).
