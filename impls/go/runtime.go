package main

import (
	"os"
	"path/filepath"
	"strconv"
	"strings"
	"time"
)

// adapter abstracts a runtime (claude-code / cursor / opencode / generic). It is
// instantiated by a switch (no reflection). Adapters read their attributes from
// the effective runtime record (sc.eff): the selected runtime merged with the
// role's runtime_overrides.
type adapter interface {
	promptPath(worktree string) string
	writePrompt(role, rolesDir, worktree, path string, cfg *config) error
	buildArgv(session, prompt, model string, sc *spawnCtx) []string
	env() []string
	postSpawn(session, worktree string)
}

// runtimeKnown reports whether name is a built-in adapter or a config-defined
// generic runtime (.runtimes.<name>.bin is non-empty). Mirrors bash
// runtime_known: a generic runtime needs a bin to be launchable.
func runtimeKnown(name string, cfg *config) bool {
	switch name {
	case "claude-code", "cursor", "opencode":
		return true
	}
	return cfg.get("runtimes", name, "bin") != ""
}

func adapterFor(name string, cfg *config) (adapter, error) {
	switch name {
	case "claude-code":
		return ccAdapter{}, nil
	case "cursor":
		return cursorAdapter{}, nil
	case "opencode":
		return opencodeAdapter{}, nil
	}
	// A non-built-in runtime is allowed if defined in config with a bin (SPEC §3.3).
	if cfg.get("runtimes", name, "bin") != "" {
		return genericAdapter{name: name}, nil
	}
	return nil, errf(exGeneric, "unknown runtime: %s", name)
}

func containsAny(s string, subs ...string) bool {
	for _, sub := range subs {
		if strings.Contains(s, sub) {
			return true
		}
	}
	return false
}

// --- claude-code ---
// No ~/.claude.json mutation (removed from SPEC); trust is in-pane (postSpawn).
type ccAdapter struct{}

func (ccAdapter) promptPath(wt string) string {
	return filepath.Join(wt, ".gorkorch/.spawn/system-prompt.md")
}
func (ccAdapter) writePrompt(role, rolesDir, wt, path string, cfg *config) error {
	return composePrompt(role, rolesDir, wt, path, cfg)
}
func (ccAdapter) buildArgv(session, prompt, model string, sc *spawnCtx) []string {
	bin := sc.effGet("bin")
	if bin == "" {
		bin = "claude"
	}
	argv := []string{bin, "--dangerously-skip-permissions", "--disallowedTools", "AskUserQuestion"}
	if s := sc.effGet("settings"); s != "" {
		argv = append(argv, "--settings", expandTilde(s))
	}
	argv = append(argv, "--name", session, "--append-system-prompt-file", prompt)
	// extra_args are appended uniformly by cmdSpawn (with ${var} interpolation).
	if model != "" {
		argv = append(argv, "--model", model)
	}
	return argv
}
func (ccAdapter) env() []string { return []string{"CLAUDE_CODE_ENABLE_PROMPT_SUGGESTION=false"} }
func (ccAdapter) postSpawn(session, wt string) {
	timeout := 15
	if v := os.Getenv("GORK_AUTOACCEPT_TIMEOUT"); v != "" {
		if n, err := strconv.Atoi(v); err == nil {
			timeout = n
		}
	}
	for i := 0; i < timeout*5; i++ {
		if containsAny(capturePane(session), "bypass permissions", "Bypass Permissions", "Do you want to proceed") {
			_, _ = tRun("send-keys", "-t", session, "2", "Enter")
			return
		}
		time.Sleep(200 * time.Millisecond)
	}
	warn("claude bypass-permissions dialog not seen within %ds (continuing)", timeout)
}

// --- cursor ---
type cursorAdapter struct{}

func (cursorAdapter) promptPath(wt string) string { return filepath.Join(wt, ".cursor/rules/role.md") }
func (cursorAdapter) writePrompt(role, rolesDir, wt, path string, cfg *config) error {
	if err := os.MkdirAll(filepath.Dir(path), 0o755); err != nil {
		return err
	}
	body := "---\nalwaysApply: true\n---\n\n" + composeString(role, rolesDir, wt, cfg)
	return os.WriteFile(path, []byte(body), 0o644)
}
func (cursorAdapter) buildArgv(session, prompt, model string, sc *spawnCtx) []string {
	bin := sc.effGet("bin")
	if bin == "" {
		bin = "cursor-agent"
	}
	argv := []string{bin}
	if model != "" {
		argv = append(argv, "--model", model)
	}
	return argv
}
func (cursorAdapter) env() []string { return nil }
func (cursorAdapter) postSpawn(session, wt string) {
	root := envOr("GORK_CURSOR_ROOT", filepath.Join(os.Getenv("HOME"), ".cursor"))
	san := strings.NewReplacer("/", "_", " ", "_").Replace(wt)
	dir := filepath.Join(root, "projects", san)
	if os.MkdirAll(dir, 0o755) == nil {
		_ = os.WriteFile(filepath.Join(dir, ".workspace-trusted"), nil, 0o644)
	}
}

// --- opencode ---
type opencodeAdapter struct{}

func (opencodeAdapter) promptPath(wt string) string {
	role := strings.SplitN(filepath.Base(wt), "_", 2)[0]
	return filepath.Join(wt, ".opencode/agents", role+".md")
}
func (opencodeAdapter) writePrompt(role, rolesDir, wt, path string, cfg *config) error {
	if err := os.MkdirAll(filepath.Dir(path), 0o755); err != nil {
		return err
	}
	if err := composePrompt(role, rolesDir, wt, path, cfg); err != nil {
		return err
	}
	j := "{\n  \"permission\": { \"question\": \"deny\" },\n  \"external_directory\": []\n}\n"
	return os.WriteFile(filepath.Join(wt, "opencode.json"), []byte(j), 0o644)
}
func (opencodeAdapter) buildArgv(session, prompt, model string, sc *spawnCtx) []string {
	bin := sc.effGet("bin")
	if bin == "" {
		bin = "opencode"
	}
	role := strings.SplitN(session, "_", 2)[0]
	argv := []string{bin, "--agent", role}
	if model != "" {
		argv = append(argv, "--model", model)
	}
	return argv
}
func (opencodeAdapter) env() []string                { return nil }
func (opencodeAdapter) postSpawn(session, wt string) {}

// cursor polls for input-ready before the first turn (detected by spawn via a
// type assertion, so it's not part of the adapter interface). (SPEC §2.1 cursor)
func (cursorAdapter) waitInputReady(session string, sc *spawnCtx) {
	pats := sc.effList("input_ready_patterns")
	if len(pats) == 0 {
		return
	}
	timeout := 45
	if v := os.Getenv("GORK_INPUT_WAIT_TIMEOUT"); v != "" {
		if n, err := strconv.Atoi(v); err == nil {
			timeout = n
		}
	}
	for i := 0; i < timeout*5; i++ {
		cap := capturePane(session)
		for _, p := range pats {
			if p != "" && strings.Contains(cap, p) {
				return
			}
		}
		time.Sleep(200 * time.Millisecond)
	}
}

// --- generic (config-defined) runtime (SPEC §3.3) ---
type genericAdapter struct{ name string }

func (g genericAdapter) promptPath(wt string) string {
	// prompt_file resolution needs the effective record; spawn passes it down via
	// promptPathFor below. promptPath uses the default; the override is applied in
	// cmdSpawn through promptPathFor.
	return filepath.Join(wt, ".gorkorch/.spawn/system-prompt.md")
}

// promptPathFor honors a config-defined prompt_file from the effective record.
func (g genericAdapter) promptPathFor(wt string, sc *spawnCtx) string {
	pf := sc.effGet("prompt_file")
	if pf == "" {
		pf = ".gorkorch/.spawn/system-prompt.md"
	}
	return filepath.Join(wt, pf)
}
func (g genericAdapter) writePrompt(role, rolesDir, wt, path string, cfg *config) error {
	return composePrompt(role, rolesDir, wt, path, cfg)
}
func (g genericAdapter) buildArgv(session, prompt, model string, sc *spawnCtx) []string {
	bin := sc.effGet("bin")
	if bin == "" {
		bin = g.name
	}
	argv := []string{bin}
	argv = append(argv, sc.effList("args")...)
	if model != "" {
		argv = append(argv, "--model", model)
	}
	return argv
}
func (g genericAdapter) env() []string                { return nil }
func (g genericAdapter) postSpawn(session, wt string) {}
