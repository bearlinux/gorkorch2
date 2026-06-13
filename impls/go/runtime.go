package main

import (
	"os"
	"path/filepath"
	"strconv"
	"strings"
	"time"
)

// adapter abstracts a runtime (claude-code / cursor / opencode). Instantiated by
// a switch (no reflection).
type adapter interface {
	promptPath(worktree string) string
	writePrompt(role, rolesDir, worktree, path string, cfg *config) error
	buildArgv(session, prompt, model string, cfg *config) []string
	env() []string
	postSpawn(session, worktree string)
}

func adapterFor(name string) (adapter, error) {
	switch name {
	case "claude-code":
		return ccAdapter{}, nil
	case "cursor":
		return cursorAdapter{}, nil
	case "opencode":
		return opencodeAdapter{}, nil
	default:
		return nil, errf(exGeneric, "unknown runtime: %s", name)
	}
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
func (ccAdapter) buildArgv(session, prompt, model string, cfg *config) []string {
	bin := cfg.get("runtimes", "claude-code", "bin")
	if bin == "" {
		bin = "claude"
	}
	argv := []string{bin, "--dangerously-skip-permissions", "--disallowedTools", "AskUserQuestion"}
	if s := cfg.get("runtimes", "claude-code", "settings"); s != "" {
		argv = append(argv, "--settings", expandTilde(s))
	}
	argv = append(argv, "--name", session, "--append-system-prompt-file", prompt)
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
func (cursorAdapter) buildArgv(session, prompt, model string, cfg *config) []string {
	bin := cfg.get("runtimes", "cursor", "bin")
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
func (opencodeAdapter) buildArgv(session, prompt, model string, cfg *config) []string {
	bin := cfg.get("runtimes", "opencode", "bin")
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
func (opencodeAdapter) env() []string              { return nil }
func (opencodeAdapter) postSpawn(session, wt string) {}
