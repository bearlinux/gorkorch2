package main

import (
	"embed"
	"io/fs"
	"os"
	"path/filepath"
)

// embedded carries the shared example config + roles, materialized into
// impls/go/embedded by build.sh (go:embed can't follow the config symlink), so a
// standalone binary can `gork setup` with no config/ beside it.
//
//go:embed embedded
var embedded embed.FS

// deployEmbedded copies the embedded example tree into cityDir (absent-only).
// Returns false if nothing is embedded (e.g. a bare `go build` without build.sh).
func deployEmbedded(cityDir string) bool {
	entries, err := embedded.ReadDir("embedded")
	if err != nil || len(entries) == 0 {
		return false
	}
	_ = fs.WalkDir(embedded, "embedded", func(p string, d fs.DirEntry, err error) error {
		if err != nil || p == "embedded" {
			return nil
		}
		rel := p[len("embedded/"):]
		dst := filepath.Join(cityDir, rel)
		if d.IsDir() {
			_ = os.MkdirAll(dst, 0o755)
			return nil
		}
		if _, e := os.Stat(dst); e == nil {
			return nil // absent-only
		}
		data, e := embedded.ReadFile(p)
		if e != nil {
			return nil
		}
		_ = os.MkdirAll(filepath.Dir(dst), 0o755)
		_ = os.WriteFile(dst, data, 0o644)
		return nil
	})
	return true
}
