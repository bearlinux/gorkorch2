package main

import (
	"path/filepath"
	"strings"
)

func cmdKill(args []string) error {
	force, allStopped := false, false
	cliRepo, target := "", ""
	for i := 0; i < len(args); i++ {
		switch args[i] {
		case "--force":
			force = true
		case "--all-stopped":
			allStopped = true
		case "--repo":
			if i+1 < len(args) {
				i++
				cliRepo = args[i]
			}
		default:
			if strings.HasPrefix(args[i], "-") {
				return errf(exGeneric, "unknown kill option: %s", args[i])
			}
			target = args[i]
		}
	}

	cfg := loadConfig()
	repo := cfg.resolve(cliRepo, "", "default_repo")
	mirror := mirrorPath(repo)
	cityDir := envOr("GORK_CITY_DIR", expandTilde(cfg.get("city_dir")))

	if allStopped {
		out, _ := tRun("list-windows", "-t", city(), "-F", "#{window_name}|#{pane_dead}")
		for _, line := range strings.Split(out, "\n") {
			if strings.TrimSpace(line) == "" {
				continue
			}
			f := strings.SplitN(line, "|", 2)
			if len(f) < 2 || f[0] == "_placeholder" || f[1] != "1" {
				continue
			}
			worktreeRemove(mirror, "force", filepath.Join(cityDir, "worktrees", f[0]))
			killWindow(f[0])
		}
		return nil
	}

	if target == "" {
		return errf(exGeneric, "usage: gork kill <session> | --all-stopped")
	}
	win, code := resolveWindow(target)
	if code == exNotFound {
		return errf(exNotFound, "session not found: %s", target)
	}
	if code != 0 {
		return errf(exGeneric, "ambiguous target: %s", target)
	}
	wt := filepath.Join(cityDir, "worktrees", win)
	if !force && isDirty(wt) {
		return errf(exRefused, "refused: %s worktree has uncommitted work; use --force", win)
	}
	worktreeRemove(mirror, "force", wt)
	killWindow(win)
	return nil
}
