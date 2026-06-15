# Contributing to gorkorch2

gorkorch2 is one contract implemented five times. The invariant that keeps the
implementations honest is the **conformance suite**: every impl
(`bash`, `go`, `python`, `java`, `kotlin`) must pass the same `conformance/cases/`
against a deterministic stub runtime. If you change behaviour, you change the
contract — deliberately — and bring all five along.

## The contract, in three layers

1. **`SPEC.md`** — the normative behaviour: commands, exit codes, spawn order,
   config topology, prompt composition. This is the source of truth.
2. **`config/schema/*.json`** — draft-07 JSON Schemas for `city.yaml` and
   `cities.yaml`; every impl embeds them and validates config before writing.
3. **`conformance/`** — the executable lock. `cases/*.sh` assert on **parsed
   values and exit codes**, never on formatting, so they bind behaviour without
   over-constraining any language. `bash` is the reference/oracle impl.

`SPEC.md`, `config/`, and `conformance/` are shared. Treat them as frozen when
porting: if an impl can't pass a case, the impl is wrong, not the case — never
weaken the suite to make a port go green.

## Workflow for a behaviour change

Spec-first, test-first, reference-first, then port:

1. **Spec.** Update `SPEC.md` to describe the new behaviour.
2. **Schema.** If the config shape changes, update `config/schema/*.json` (and
   the `config/*.example.yaml` examples) to match.
3. **Conformance (TDD).** Add or extend a case in `conformance/cases/`. Run it,
   watch it fail.
4. **Reference.** Implement in `impls/bash/gork` until the case is green and the
   whole suite still passes.
5. **Port.** Bring `go`, `python`, `java`, `kotlin` to the same green. The bash
   impl is the behavioural model to mirror.
6. **PR.** One focused PR per change (or per impl for large ports). The
   conformance result is the review gate.

For a pure port (no behaviour change), skip steps 1–3 — the cases already exist;
just make your impl pass them.

## Running conformance

```bash
bash conformance/run.sh "$PWD/impls/<impl>/<binary>"          # full suite
bash conformance/run.sh "$PWD/impls/<impl>/<binary>" 25-spawn 46-model   # subset (name substrings)
```

Always use an **absolute** path to the binary: the harness symlinks it into a
throwaway `$bindir`, so a relative path dangles there and silently tests a
system-installed `gork` instead.

## Build & test per impl

| Impl | Build | Conformance target |
|---|---|---|
| bash | none | `impls/bash/gork` |
| go | `bash impls/go/build.sh` | `impls/go/gork` |
| python | `bash impls/python/deps.sh fetch` (source); `… native` (frozen) | `impls/python/gork` or `impls/python/dist/gork.bin` |
| java | `bash impls/java/deps.sh fetch && bash impls/java/build.sh native` (`classes` for the fast JVM loop) | `impls/java/gork` (native) or `impls/java/gork-jvm` |
| kotlin | `bash impls/kotlin/deps.sh fetch && bash impls/kotlin/build.sh native` (`classes` for the JVM loop) | `impls/kotlin/gork` (native) or `impls/kotlin/gork-jvm` |

For the JVM impls, iterate on the fast `classes`/`gork-jvm` path and confirm the
native binary at the end (native-only failures are almost always missing
reflection/resource config). Build artifacts (`classes/`, native binaries,
`dist/`, venvs, fetched jars) are gitignored — don't commit them.

Dependencies are pinned per impl in `deps.sh` (`deps.sh check` reports drift;
`deps.sh fetch` materializes them). The shared `config/` is symlinked into each
impl; the compiled impls embed it at build time, so config changes reach a binary
on its next rebuild.

## Conventions

- Branch off `master`, one branch per PR.
- **TDD by default** for features and bugfixes — the failing conformance case
  comes first.
- **Root cause over surface fix** — if behaviour is wrong, fix the spec/impl, not
  the symptom.
- Conformance asserts values, not byte-for-byte output; keep it that way so it
  stays language-neutral.
