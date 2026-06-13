package main

import (
	"io"
	"os"
	"path/filepath"
)

func cmdSetup(args []string) error {
	for i := 0; i < len(args); i++ {
		switch args[i] {
		case "--runtime", "--model":
			if i+1 < len(args) {
				i++
			}
		}
	}
	cfg := loadConfig()
	cityDir := envOr("GORK_CITY_DIR", expandTilde(cfg.get("city_dir")))
	if cityDir == "" {
		cityDir = filepath.Join(os.Getenv("HOME"), ".local/share/gork")
	}
	for _, d := range []string{"mirrors", "worktrees", "roles"} {
		_ = os.MkdirAll(filepath.Join(cityDir, d), 0o755)
	}

	// Deploy examples: a config/ beside the binary wins (lets you ship/override
	// it); else fall back to the copy embedded in the binary; else warn.
	exe, _ := os.Executable()
	cfgDir := filepath.Join(filepath.Dir(exe), "config")
	if fileExists(filepath.Join(cfgDir, "city.example.yaml")) {
		_ = copyIfAbsent(filepath.Join(cfgDir, "city.example.yaml"), filepath.Join(cityDir, "city.example.yaml"))
		_ = copyIfAbsent(filepath.Join(cfgDir, "rig.example.yaml"), filepath.Join(cityDir, "rig.example.yaml"))
		_ = copyTreeIfAbsent(filepath.Join(cfgDir, "roles"), filepath.Join(cityDir, "roles"))
	} else if !deployEmbedded(cityDir) {
		warn("no example config to deploy (no config/ beside the binary and none embedded)")
	}

	if repo := cfg.get("default_repo"); repo != "" {
		main := expandTilde(cfg.get("repos", repo, "path"))
		if fi, err := os.Stat(main); main != "" && err == nil && fi.IsDir() {
			_, _ = ensureMirror(repo, main)
		}
	}
	warn("setup complete in %s", cityDir)
	return nil
}

func copyIfAbsent(src, dst string) error {
	if _, err := os.Stat(dst); err == nil {
		return nil
	}
	in, err := os.Open(src)
	if err != nil {
		return nil
	}
	defer in.Close()
	if err := os.MkdirAll(filepath.Dir(dst), 0o755); err != nil {
		return err
	}
	out, err := os.Create(dst)
	if err != nil {
		return err
	}
	defer out.Close()
	_, err = io.Copy(out, in)
	return err
}

func copyTreeIfAbsent(src, dst string) error {
	entries, err := os.ReadDir(src)
	if err != nil {
		return nil
	}
	for _, e := range entries {
		s := filepath.Join(src, e.Name())
		d := filepath.Join(dst, e.Name())
		if e.IsDir() {
			_ = os.MkdirAll(d, 0o755)
			_ = copyTreeIfAbsent(s, d)
		} else {
			_ = copyIfAbsent(s, d)
		}
	}
	return nil
}
