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

