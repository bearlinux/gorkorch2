package main

import (
	"os"
	"path/filepath"
	"strings"
)

func cmdClose(args []string) error {
	target := ""
	if len(args) > 0 {
		target = args[0]
	}
	cfg := loadConfig()

	var win string
	if target != "" {
		w, code := resolveWindow(target)
		if code == exNotFound {
			return errf(exNotFound, "session not found: %s", target)
		}
		if code != 0 {
			return errf(exRefused, "ambiguous target: %s", target)
		}
		win = w
	} else {
		w, ok := paneWindowName()
		if !ok || !strings.Contains(w, "_") {
			return errf(exRefused, "cannot self-resolve calling window ($TMUX_PANE)")
		}
		win = w
	}

	role, _ := parseSession(win)
	persistent := cfg.get("roles", role, "persistent")
	cityDir := envOr("GORK_CITY_DIR", expandTilde(cfg.get("city_dir")))
	worktree := filepath.Join(cityDir, "worktrees", win)
	mirror := mirrorPath(cfg.get("default_repo"))

	// chdir out before removing the worktree (git refuses to remove the worktree
	// you're standing in); remove-before-kill (self-close dies with its pane).
	if cityDir != "" {
		_ = os.Chdir(cityDir)
	} else {
		_ = os.Chdir("/")
	}
	if persistent != "true" {
		worktreeRemove(mirror, "force", worktree)
	}
	killWindow(win)
	return nil
}
