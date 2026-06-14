package main

import (
	"os"
	"os/exec"
	"strconv"
	"strings"
	"time"
)

func socket() string {
	if s := os.Getenv("GORK_TMUX_SOCKET"); s != "" {
		return s
	}
	return "default"
}

func tCmd(args ...string) *exec.Cmd {
	return exec.Command("tmux", append([]string{"-L", socket()}, args...)...)
}

func tRun(args ...string) (string, error) {
	out, err := tCmd(args...).Output()
	return string(out), err
}

func city() string {
	if v := os.Getenv("GORK_CITY"); v != "" {
		return v
	}
	return loadConfig().get("city")
}

// index|name|pane_pid per live window (placeholder included; callers filter).
func listWindowsRaw() string {
	out, _ := tRun("list-windows", "-t", city(), "-F", "#{window_index}|#{window_name}|#{pane_pid}")
	return out
}

// Resolve the calling pane's window name via $TMUX_PANE (plain tmux: in-pane
// $TMUX points at the right server regardless of socket).
func paneWindowName() (string, bool) {
	if os.Getenv("TMUX_PANE") == "" {
		return "", false
	}
	out, err := exec.Command("tmux", "display-message", "-p", "-t", os.Getenv("TMUX_PANE"), "#{window_name}").Output()
	if err != nil {
		return "", false
	}
	return strings.TrimSpace(string(out)), true
}

func ensureSession() {
	if err := tCmd("has-session", "-t", city()).Run(); err != nil {
		_ = tCmd("new-session", "-d", "-s", city(), "-n", "_placeholder").Run()
	}
}

func windowExists(name string) bool {
	out, _ := tRun("list-windows", "-t", city(), "-F", "#{window_name}")
	for _, l := range strings.Split(out, "\n") {
		if l == name {
			return true
		}
	}
	return false
}

// resolveWindow returns the single matching window name, or ("", code) with
// code exNotFound (none) or exRefused (ambiguous).
func resolveWindow(q string) (string, int) {
	out, _ := tRun("list-windows", "-t", city(), "-F", "#{window_name}")
	var matches []string
	for _, l := range strings.Split(out, "\n") {
		if l == q {
			matches = append(matches, l)
		}
	}
	switch len(matches) {
	case 0:
		return "", exNotFound
	case 1:
		return matches[0], 0
	default:
		return "", exRefused
	}
}

func capturePane(target string) string {
	out, _ := tRun("capture-pane", "-t", target, "-p")
	return out
}

// pasteInject delivers literal text then a SEPARATE Enter (bracketed paste
// absorbs an inline Enter). (SPEC §2.1)
func pasteInject(target, text string) {
	_ = tCmd("send-keys", "-t", target, "-l", "--", text).Run()
	time.Sleep(50 * time.Millisecond)
	_ = tCmd("send-keys", "-t", target, "Enter").Run()
}

func killWindow(name string) { _ = tCmd("kill-window", "-t", name).Run() }

func shQuote(s string) string {
	if s == "" {
		return "''"
	}
	return "'" + strings.ReplaceAll(s, "'", `'\''`) + "'"
}

func shJoin(argv []string) string {
	parts := make([]string, len(argv))
	for i, a := range argv {
		parts[i] = shQuote(a)
	}
	return strings.Join(parts, " ")
}

// newWindow creates a detached window at cwd with env (K=V) and runs argv. It
// enforces the tmux command-arg length limit (prompt is delivered by file).
func newWindow(name, cwd string, env, argv []string) error {
	args := []string{"-L", socket(), "new-window", "-d", "-t", city(), "-n", name, "-c", cwd}
	for _, e := range env {
		args = append(args, "-e", e)
	}
	args = append(args, shJoin(argv))
	total := 0
	for _, a := range args {
		total += len(a) + 1
	}
	maxBytes := 8192
	if v := os.Getenv("TMUX_COMMAND_MAX_BYTES"); v != "" {
		if n, err := strconv.Atoi(v); err == nil {
			maxBytes = n
		}
	}
	if total > maxBytes {
		return errf(exGeneric, "tmux new-window command too long (%d bytes); reduce env/args", total)
	}
	return exec.Command("tmux", args...).Run()
}
