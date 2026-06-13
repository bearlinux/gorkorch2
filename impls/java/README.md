# gork-java

The **Java 25 / GraalVM native-image** implementation of `gork` — the bake-off's
JVM contender. Scope is the **§4.1 vertical**: `spawn`, `list`, `send`, `close`,
`whoami` against `claude-code`. (Deferred: `kill watch usage setup`,
cursor/opencode.)

## Dependencies

- Build: GraalVM JDK 25 (`javac` + `native-image`) at `~/apps/graalvm-jdk-25.0.3+9.1`
  (override with `GRAALVM_HOME`). **No build system, no jars.**
- Runtime on the target: `git`, `tmux`, and **`yq`** (config is read by shelling
  out to yq — see *Design note*). `jq` only for the conformance assertions.

## Build & test

```bash
bash impls/java/build.sh classes     # fast: javac -> classes/ (dev)
bash impls/java/build.sh native      # javac + native-image -> ./gork (~20s)

# conformance (same suite as every impl), vertical subset:
bash conformance/run.sh "$PWD/impls/java/gork" "00 11 12 23 24 31 32"      # native, 7/7
bash conformance/run.sh "$PWD/impls/java/gork-jvm" "00 11 12 23 24 31 32"  # JVM launcher, 7/7
```

`gork-jvm` is a dev launcher (runs on the JVM for fast iteration); `gork` is the
shipped native binary. Both resolve through symlinks so the harness can put them
on PATH as `gork`.

## Three-way scorecard (measured 2026-06-12/13)

| Metric | bash (full) | go (vertical) | **java (vertical, native)** |
|---|---|---|---|
| Deploy artifact | source tree | **3.86 MB** binary | **13 MB** binary |
| Runtime deps on target | git, tmux, **yq**, `bash≥4` | git, tmux | git, tmux, **yq** |
| Cold start, `gork list` p50 | ~4.7 ms | ~3.8 ms | **~3.7 ms** |
| LOC | 765 (9 cmds + 3 adapters) | 950 (5 + 1) | **728 (5 + 1)** |
| Build | none | `go build` (fast) | `javac` + native-image (**~20 s**) |

### What the JVM contender proved

- **Startup parity with Go.** GraalVM native-image starts in ~3.7 ms — indistinguishable
  from Go and faster than bash. The "JVM can't do fast CLIs" objection is dead for
  native-image; the cost is **build time (~20 s)** and **binary size (3.4× Go)**.
- **Modern Java is not verbose here.** 728 LOC — *fewer* than Go's 950 — thanks to
  records, switch expressions, and `var`. (Some of that is also because Java shells
  config to yq rather than modelling structs.)
- **No reflection ⇒ trivial native build.** Pure `ProcessBuilder` + `java.nio` +
  `String` needs zero reachability metadata; `--no-fallback` just works.

### Design note (honest caveat)

This impl reads config by **shelling out to `yq`**, which keeps the native build
dependency-free but adds a **runtime `yq` dependency** that Go avoids (Go embeds
`yaml.v3`). A SnakeYAML-based Java would drop the `yq` runtime dep but add a build
system (Maven/Gradle) + reflection config for native-image. That's a deliberate
trade made for this vertical, not an inherent JVM limitation — worth flagging when
comparing the deploy stories.
