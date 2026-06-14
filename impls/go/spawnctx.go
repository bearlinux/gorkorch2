package main

import (
	"os"
	"os/exec"
	"strings"
)

// spawnCtx carries the documented ${var} interpolation scalars plus the
// effective runtime record (the selected runtime ⊕ the role's runtime_overrides)
// the adapters / hooks / extra_* read. (SPEC §2.1)
type spawnCtx struct {
	vars map[string]string // documented interpolation scalars
	eff  map[string]any    // effective runtime record
	role string
}

// computeEffectiveRuntime merges .runtimes.<rt> with .roles.<role>.runtime_overrides:
// scalars and lists REPLACE, maps (extra_env) SHALLOW-MERGE. (SPEC §2.1)
func computeEffectiveRuntime(cfg *config, runtime, role string) map[string]any {
	base, _ := navigate(cfg.raw, []string{"runtimes", runtime}).(map[string]any)
	ovr, _ := navigate(cfg.raw, []string{"roles", role, "runtime_overrides"}).(map[string]any)
	out := map[string]any{}
	for k, v := range base {
		out[k] = v
	}
	for k, ov := range ovr {
		if bm, bok := out[k].(map[string]any); bok {
			if om, ook := ov.(map[string]any); ook {
				// maps shallow-merge (e.g. extra_env)
				merged := map[string]any{}
				for kk, vv := range bm {
					merged[kk] = vv
				}
				for kk, vv := range om {
					merged[kk] = vv
				}
				out[k] = merged
				continue
			}
		}
		// scalars and lists replace
		out[k] = ov
	}
	return out
}

// effGet reads a scalar from the effective runtime record.
func (sc *spawnCtx) effGet(key string) string { return scalar(sc.eff[key]) }

// effList reads a list from the effective runtime record.
func (sc *spawnCtx) effList(key string) []string {
	arr, ok := sc.eff[key].([]any)
	if !ok {
		return nil
	}
	out := make([]string, 0, len(arr))
	for _, e := range arr {
		out = append(out, scalar(e))
	}
	return out
}

// effEnvLines returns the effective runtime's extra_env as KEY=VALUE lines, with
// each value ${var}-interpolated acyclically (values do not see other extra_env
// keys). Returns an error (exit 2) on an unknown ${var}.
func (sc *spawnCtx) effEnvLines() ([]string, error) {
	m, ok := sc.eff["extra_env"].(map[string]any)
	if !ok {
		return nil, nil
	}
	out := make([]string, 0, len(m))
	for k, v := range m {
		iv, err := sc.interp(scalar(v))
		if err != nil {
			return nil, err
		}
		out = append(out, k+"="+iv)
	}
	return out, nil
}

// ctxLookup resolves an interpolation var: a documented scalar first, then a
// real environment variable.
func (sc *spawnCtx) ctxLookup(k string) (string, bool) {
	if v, ok := sc.vars[k]; ok {
		return v, true
	}
	if v, ok := os.LookupEnv(k); ok {
		return v, true
	}
	return "", false
}

// interp interpolates ${var} in s from the spawn context. $$ -> literal $,
// $${ -> literal ${. An unknown ${var} aborts the spawn (exit 2). (SPEC §2.1)
func (sc *spawnCtx) interp(s string) (string, error) {
	var b strings.Builder
	n := len(s)
	for i := 0; i < n; {
		ch := s[i]
		if ch == '$' {
			var nx byte
			if i+1 < n {
				nx = s[i+1]
			}
			switch nx {
			case '$':
				b.WriteByte('$')
				i += 2
				continue
			case '{':
				rest := s[i+2:]
				end := strings.IndexByte(rest, '}')
				if end < 0 {
					return "", errf(exGeneric, "unterminated ${ in: %s", s)
				}
				name := rest[:end]
				val, ok := sc.ctxLookup(name)
				if !ok {
					return "", errf(exGeneric, "unknown ${%s} in: %s", name, s)
				}
				b.WriteString(val)
				i += 3 + len(name)
				continue
			default:
				b.WriteByte('$')
				i++
				continue
			}
		}
		b.WriteByte(ch)
		i++
	}
	return b.String(), nil
}

// hookSpec is a resolved hook: a script path plus (interpolated) args. For a
// bare-string hook, script holds the command and shell is true.
type hookSpec struct {
	script string
	args   []string
	shell  bool // run via `bash -c`
	set    bool // a hook is configured at this key
}

// resolveHook reads a hook from the effective runtime record. A string hook runs
// via `bash -c`; a {script, args} hook execs the script with ${var}-interpolated
// args. Returns set=false when no hook is configured at key.
func (sc *spawnCtx) resolveHook(key string) (hookSpec, error) {
	v, ok := sc.eff[key]
	if !ok || v == nil {
		return hookSpec{}, nil
	}
	switch t := v.(type) {
	case string:
		if t == "" {
			return hookSpec{}, nil
		}
		return hookSpec{script: t, shell: true, set: true}, nil
	case map[string]any:
		script := scalar(t["script"])
		if script == "" {
			return hookSpec{}, nil
		}
		hs := hookSpec{script: expandTilde(script), set: true}
		if arr, aok := t["args"].([]any); aok {
			for _, a := range arr {
				ia, err := sc.interp(scalar(a))
				if err != nil {
					return hookSpec{}, err
				}
				hs.args = append(hs.args, ia)
			}
		}
		return hs, nil
	}
	return hookSpec{}, nil
}

// display renders a hook as a one-line "script arg arg" string (for --dry-run).
func (h hookSpec) display() string {
	if !h.set {
		return ""
	}
	if len(h.args) == 0 {
		return h.script
	}
	return h.script + " " + strings.Join(h.args, " ")
}

// runHook executes the hook with the given cwd. Identity env (AGENT_*) is
// exported. Returns the hook's exit status as an error when non-zero.
func (h hookSpec) run(cwd, role, slug, session, cty string) error {
	if !h.set {
		return nil
	}
	var c *exec.Cmd
	if h.shell {
		c = exec.Command("bash", "-c", h.script)
	} else {
		c = exec.Command(h.script, h.args...)
	}
	// Mirror bash `cd "$cwd" 2>/dev/null || cd /`: a missing cwd must not turn into
	// a spurious hook failure (exit 4) — run from / instead.
	if fi, err := os.Stat(cwd); err != nil || !fi.IsDir() {
		cwd = "/"
	}
	c.Dir = cwd
	c.Env = append(os.Environ(),
		"AGENT_ROLE="+role, "AGENT_SLUG="+slug, "AGENT_SESSION="+session, "AGENT_CITY="+cty)
	return c.Run()
}
