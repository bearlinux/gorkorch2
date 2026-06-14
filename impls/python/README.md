# gork-python

The **Python** implementation of `gork` — full spec surface (all nine commands +
all three runtime adapters) in a single `gork.py`, config via **PyYAML** and
schema validation via **jsonschema**. Two deploy forms: **ship-source**
(python3 + PyYAML + jsonschema) and a **PyInstaller frozen binary**
(self-contained).

## Dependencies

- Source form: `python3` (3.11+) + **PyYAML** + **jsonschema** + `git`, `tmux`.
- Frozen binary: `git`, `tmux` only (CPython + PyYAML + jsonschema bundled).
- `jq` only for the conformance assertions.

jsonschema backs the `gork config` validator (SPEC §2.9, §4): every `config`
write validates the merged document against the embedded draft-07 schema before
writing (schema-invalid -> exit 2). When jsonschema is absent in the source
form, validation degrades to a WARN-and-skip; the frozen build bundles it so
validation is always active.

## Dependencies — confirm you're current

```bash
bash impls/python/deps.sh fetch    # venv with pinned PyYAML + jsonschema (requirements.txt)
bash impls/python/deps.sh check    # venv PyYAML vs PyPI latest
```
Pinned `PyYAML==6.0.3`, `jsonschema==4.26.0`.

## Build & test

```bash
bash impls/python/deps.sh fetch                       # venv (once)
bash conformance/run.sh "$PWD/impls/python/gork"      # source form, 27/27

bash impls/python/deps.sh native                      # PyInstaller onefile -> dist/gork.bin
bash conformance/run.sh "$PWD/impls/python/dist/gork.bin"   # frozen binary, 27/27
```

## Five-way scorecard (full surface + all gaps closed; measured 2026-06-13)

| Metric | bash | go | java (native) | kotlin (native) | **python** |
|---|---|---|---|---|---|
| Deploy artifact | source | 3.96 MB | ~15 MB | ~15.7 MB | source **or** 8.5 MB frozen |
| Runtime deps (beyond git/tmux) | `yq`,`bash≥4` | none | none | none | `python3`+PyYAML (source) / none (frozen) |
| Cold start `gork list` p50 | ~4.7 ms | ~3.8 ms | ~3.7 ms | ~3.7 ms | **~32 ms src / ~74 ms frozen** |
| LOC (9 cmds + 3 adapters + gaps + help) | 991 | 1633 | 1365 | 937 | **1032** |
| Build | none | ~2.2 s | native ~23–35 s | native ~28–30 s | none (src) / ~5 s frozen |
| Conformance | 22/22 | 22/22 | 22/22 | 22/22 | 22/22 (both forms) |

### What Python showed

- **Startup is the weak axis** — ~32 ms (CPython + `import yaml`) to ~74 ms
  (PyInstaller onefile unpacks to /tmp each run), i.e. **~10–23× the native
  binaries**. For a CLI invoked in tight loops (deacon dispatch, watch polling)
  that's the one place Python materially lags. (Nuitka or a PyInstaller `--onedir`
  build would start faster but trade away the single-file property.)
- **Mid-pack on size/LOC** — 816 LOC (more than Kotlin's 692 and bash's 756, less
  than Java/Go); the 8.5 MB frozen binary is between Go (3.96 MB) and the JVM
  natives (~15 MB).
- **Lowest-friction on a dev box** — `python3` + PyYAML are near-ubiquitous, so the
  source form often needs no build at all; the frozen binary is there when you want
  a self-contained artifact.

### Bearing on the bake-off

Doesn't lead on the metrics that have been deciding this: it's the slowest to
start and not the most concise. It's the right pick only if Python familiarity
dominates and tight-loop startup latency is a non-issue.
