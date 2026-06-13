package main

import (
	"os"
	"path/filepath"
	"strconv"
	"strings"
	"time"
)

func ccPromptPath(worktree string) string {
	return filepath.Join(worktree, ".gorkorch/.spawn/system-prompt.md")
}

// Build the claude-code argv. Launch bin from config (default 'claude'). The
// first turn is delivered by paste-inject (SPEC §2.1), not argv. No
// ~/.claude.json mutation (removed from SPEC); trust is in-pane (ccPostSpawn).
func ccBuildArgv(session, prompt, model string, cfg *config) []string {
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

func ccEnv() []string { return []string{"CLAUDE_CODE_ENABLE_PROMPT_SUGGESTION=false"} }

func containsAny(s string, subs ...string) bool {
	for _, sub := range subs {
		if strings.Contains(s, sub) {
			return true
		}
	}
	return false
}

// Poll the pane for the bypass-permissions dialog and auto-accept; fail open
// with a WARN on timeout. Timeout overridable via GORK_AUTOACCEPT_TIMEOUT.
func ccPostSpawn(session string) {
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
