package main

import (
	"embed"
	"io"
	"io/fs"
	"os"
	"path/filepath"
	"strings"
)

// embedded carries the shared example config + roles + schemas, materialized
// into impls/go/embedded by build.sh (go:embed can't follow the config symlink),
// so a standalone binary can validate config and `gork config city` with no
// config/ beside it.
//
//go:embed embedded
var embedded embed.FS

// deployEmbeddedExamples copies the embedded example files (city.example.yaml,
// cities.example.yaml) and the role set into cityDir (absent-only). The embedded
// schema/ tree is NOT deployed — it is for validation only. Returns false if
// nothing is embedded (e.g. a bare `go build` without build.sh).
func deployEmbeddedExamples(cityDir string) bool {
	entries, err := embedded.ReadDir("embedded")
	if err != nil || len(entries) == 0 {
		return false
	}
	_ = fs.WalkDir(embedded, "embedded", func(p string, d fs.DirEntry, err error) error {
		if err != nil || p == "embedded" {
			return nil
		}
		rel := p[len("embedded/"):]
		// Deploy only example configs + the role set; skip schema/.
		if rel == "schema" || strings.HasPrefix(rel, "schema/") {
			return nil
		}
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

// copyIfAbsent copies src to dst when dst does not already exist.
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

// copyTreeIfAbsent recursively copies src into dst (absent-only per file).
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
