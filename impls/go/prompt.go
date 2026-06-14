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

// layerFileEntry finds an explicit .layer_files entry by name and resolves its
// path. layer_files is an ARRAY of {name, path, relative_to?}: path is used
// as-is when absolute (/... or ~/...), else resolved against relative_to
// (worktree | city_dir | role_dir | home | cwd). (SPEC §3.2)
func layerFileEntry(name, role, rolesDir, worktree string, cfg *config) (string, bool) {
	arr, ok := navigate(cfg.raw, []string{"layer_files"}).([]any)
	if !ok {
		return "", false
	}
	for _, e := range arr {
		m, mok := e.(map[string]any)
		if !mok || scalar(m["name"]) != name {
			continue
		}
		p := scalar(m["path"])
		if p == "" {
			return "", false
		}
		if strings.HasPrefix(p, "/") || strings.HasPrefix(p, "~") {
			return expandTilde(p), true
		}
		var base string
		switch scalar(m["relative_to"]) {
		case "worktree":
			base = worktree
		case "city_dir":
			base = resolveCityDir()
		case "role_dir":
			base = filepath.Join(rolesDir, role)
		case "home":
			base = os.Getenv("HOME")
		default: // cwd (and the schema-guarded default)
			cwd, _ := os.Getwd()
			base = cwd
		}
		return filepath.Join(base, p), true
	}
	return "", false
}

// layerPath resolves a layer name to a single file path (which may not exist).
// An explicit .layer_files entry overrides the built-in location. (SPEC §3.2)
func layerPath(name, role, rolesDir, worktree string, cfg *config) string {
	if p, ok := layerFileEntry(name, role, rolesDir, worktree, cfg); ok {
		return p
	}
	switch name {
	case "role":
		return filepath.Join(rolesDir, role, "agents.md")
	case "repo":
		return filepath.Join(worktree, "AGENTS.md")
	case "user":
		return filepath.Join(configHome(), "gork/user.agents.md")
	case "city":
		return filepath.Join(resolveCityDir(), "city.agents.md")
	default:
		return "" // custom layer with no entry -> skipped
	}
}

// layersFor returns the selected layers for a role: per-role .roles.<role>.layers
// overrides the global .layers (include by listing, exclude by omitting).
func layersFor(role string, cfg *config) []string {
	if l := cfg.list("roles", role, "layers"); len(l) > 0 {
		return l
	}
	return cfg.list("layers")
}

// composePlan returns "    name|path|yes|no" lines per selected layer (--dry-run).
func composePlan(role, rolesDir, worktree string, cfg *config) []string {
	var out []string
	for _, name := range layersFor(role, cfg) {
		if name == "" {
			continue
		}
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

// composeString concatenates present layers (blank-line joined). Absent layers
// are skipped silently.
func composeString(role, rolesDir, worktree string, cfg *config) string {
	var b strings.Builder
	first := true
	for _, name := range layersFor(role, cfg) {
		if name == "" {
			continue
		}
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
	return b.String()
}

func composePrompt(role, rolesDir, worktree, out string, cfg *config) error {
	if err := os.MkdirAll(filepath.Dir(out), 0o755); err != nil {
		return err
	}
	return os.WriteFile(out, []byte(composeString(role, rolesDir, worktree, cfg)), 0o644)
}
