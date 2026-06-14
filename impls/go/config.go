package main

import (
	"fmt"
	"os"
	"path/filepath"

	"gopkg.in/yaml.v3"
)

// config holds a parsed YAML document (the active <city-dir>/city.yaml). The
// active config is located by the resolution chain (SPEC §3.1, first hit wins):
// GORK_CITY_FILE > GORK_CITY_DIR > CWD discovery > <cities-file> default > XDG
// fallback. The legacy GORK_CONFIG is retired.
type config struct{ raw map[string]any }

func expandTilde(p string) string {
	if len(p) > 0 && p[0] == '~' {
		return os.Getenv("HOME") + p[1:]
	}
	return p
}

func configHome() string {
	if v := os.Getenv("XDG_CONFIG_HOME"); v != "" {
		return v
	}
	return filepath.Join(os.Getenv("HOME"), ".config")
}

func dataHome() string {
	if v := os.Getenv("XDG_DATA_HOME"); v != "" {
		return v
	}
	return filepath.Join(os.Getenv("HOME"), ".local/share")
}

// citiesFile is the host registry of city-dir paths (a list + a default).
func citiesFile() string {
	if v := os.Getenv("GORK_CITIES_FILE"); v != "" {
		return v
	}
	return filepath.Join(configHome(), "gork/cities.yaml")
}

// xdgCityDir is the XDG fallback city-dir, used when nothing else pins one.
func xdgCityDir() string { return filepath.Join(dataHome(), "gork") }

// discoverCityDir walks up from $PWD for the nearest dir holding city.yaml.
func discoverCityDir() (string, bool) {
	d, err := os.Getwd()
	if err != nil {
		return "", false
	}
	for {
		if fileExists(filepath.Join(d, "city.yaml")) {
			return d, true
		}
		if d == "/" || d == "" {
			return "", false
		}
		d = filepath.Dir(d)
	}
}

// registryDefaultDir is the <cities-file> .default, tilde-expanded.
func registryDefaultDir() (string, bool) {
	cf := citiesFile()
	if !fileExists(cf) {
		return "", false
	}
	m := loadYAML(cf)
	if d := scalar(m["default"]); d != "" {
		return expandTilde(d), true
	}
	return "", false
}

// resolveCityDir resolves the active city-dir (holds city.yaml + worktrees/ +
// mirrors/), following the SPEC §3.1 chain.
func resolveCityDir() string {
	if f := os.Getenv("GORK_CITY_FILE"); f != "" {
		return filepath.Dir(f)
	}
	if d := os.Getenv("GORK_CITY_DIR"); d != "" {
		return d
	}
	if d, ok := discoverCityDir(); ok {
		return d
	}
	if d, ok := registryDefaultDir(); ok {
		return d
	}
	return xdgCityDir()
}

// configFile resolves the active city.yaml path.
func configFile() string {
	if f := os.Getenv("GORK_CITY_FILE"); f != "" {
		return f
	}
	return filepath.Join(resolveCityDir(), "city.yaml")
}

func loadYAML(path string) map[string]any {
	m := map[string]any{}
	if b, err := os.ReadFile(path); err == nil {
		_ = yaml.Unmarshal(b, &m)
		if m == nil {
			m = map[string]any{}
		}
	}
	return m
}

func loadConfig() *config {
	return &config{raw: loadYAML(configFile())}
}

func navigate(m map[string]any, keys []string) any {
	var cur any = m
	for _, k := range keys {
		mm, ok := cur.(map[string]any)
		if !ok {
			return nil
		}
		cur = mm[k]
	}
	return cur
}

func scalar(v any) string {
	switch t := v.(type) {
	case nil:
		return ""
	case string:
		return t
	case bool:
		if t {
			return "true"
		}
		return "false"
	case int:
		return fmt.Sprintf("%d", t)
	case int64:
		return fmt.Sprintf("%d", t)
	case float64:
		// yaml may parse numbers as int/float; render an integral float plainly.
		if t == float64(int64(t)) {
			return fmt.Sprintf("%d", int64(t))
		}
		return fmt.Sprint(t)
	default:
		return fmt.Sprint(t)
	}
}

func (c *config) get(keys ...string) string { return scalar(navigate(c.raw, keys)) }

func (c *config) list(keys ...string) []string {
	arr, ok := navigate(c.raw, keys).([]any)
	if !ok {
		return nil
	}
	out := make([]string, 0, len(arr))
	for _, e := range arr {
		out = append(out, scalar(e))
	}
	return out
}

// envLines navigates to a map and returns KEY=VALUE lines.
func (c *config) envLines(keys ...string) []string {
	m, ok := navigate(c.raw, keys).(map[string]any)
	if !ok {
		return nil
	}
	out := make([]string, 0, len(m))
	for k, v := range m {
		out = append(out, k+"="+scalar(v))
	}
	return out
}

func (c *config) resolve(cli, def string, keys ...string) string {
	if cli != "" {
		return cli
	}
	if v := c.get(keys...); v != "" {
		return v
	}
	return def
}
