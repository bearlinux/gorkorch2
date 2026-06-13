package main

import (
	"fmt"
	"os"

	"gopkg.in/yaml.v3"
)

type config struct{ raw map[string]any }

func loadConfig() *config {
	path := os.Getenv("GORK_CONFIG")
	if path == "" {
		path = os.Getenv("HOME") + "/.config/gork/city.yaml"
	}
	c := &config{raw: map[string]any{}}
	if b, err := os.ReadFile(path); err == nil {
		_ = yaml.Unmarshal(b, &c.raw)
	}
	return c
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

// envLines navigates to a map and returns KEY=VALUE lines (§344 config env).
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

func expandTilde(p string) string {
	if len(p) > 0 && p[0] == '~' {
		return os.Getenv("HOME") + p[1:]
	}
	return p
}
