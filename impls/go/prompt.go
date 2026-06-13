package main

import (
	"os"
	"path/filepath"
	"strings"
)

func envOr(k, def string) string {
	if v := os.Getenv(k); v != "" {
		return v
	}
	return def
}

func fileExists(p string) bool {
	fi, err := os.Stat(p)
	return err == nil && !fi.IsDir()
}

// Resolve a layer name to a single file path (which may not exist).
func layerPath(name, role, rolesDir, worktree string, cfg *config) string {
	switch name {
	case "role":
		return filepath.Join(rolesDir, role, "agents.md")
	case "repo":
		return filepath.Join(worktree, "AGENTS.md")
	case "user":
		if p := cfg.get("layer_files", "user"); p != "" {
			return expandTilde(p)
		}
		return filepath.Join(os.Getenv("HOME"), ".config/gork/user.agents.md")
	case "city":
		if p := cfg.get("layer_files", "city"); p != "" {
			return expandTilde(p)
		}
		return filepath.Join(envOr("GORK_CITY_DIR", "."), "city.agents.md")
	default:
		if p := cfg.get("layer_files", name); p != "" {
			return expandTilde(p)
		}
		return ""
	}
}

// Lines "    name|path|yes|no" per configured layer (for --dry-run).
func composePlan(role, rolesDir, worktree string, cfg *config) []string {
	var out []string
	for _, name := range cfg.list("layers") {
		p := layerPath(name, role, rolesDir, worktree, cfg)
		if p != "" && fileExists(p) {
			out = append(out, "    "+name+"|"+p+"|yes")
		} else {
			if p == "" {
				p = "<none>"
			}
			out = append(out, "    "+name+"|"+p+"|no")
		}
	}
	return out
}

// Concatenate present layers (blank-line joined) into out. Absent layers skip.
func composePrompt(role, rolesDir, worktree, out string, cfg *config) error {
	if err := os.MkdirAll(filepath.Dir(out), 0o755); err != nil {
		return err
	}
	var b strings.Builder
	first := true
	for _, name := range cfg.list("layers") {
		p := layerPath(name, role, rolesDir, worktree, cfg)
		if p == "" || !fileExists(p) {
			continue
		}
		data, err := os.ReadFile(p)
		if err != nil {
			continue
		}
		if !first {
			b.WriteString("\n")
		}
		first = false
		b.Write(data)
	}
	return os.WriteFile(out, []byte(b.String()), 0o644)
}
