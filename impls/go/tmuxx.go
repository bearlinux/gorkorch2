package main

import (
	"os"
	"os/exec"
	"strings"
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
