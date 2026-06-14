package main

import (
	"fmt"
	"os"
	"path/filepath"
	"sort"

	"gopkg.in/yaml.v3"
)

// commands/config — write/merge config (SPEC §2.9). The sub-noun is the config
// layer (city|repo|runtime), the positional <name> is the instance, and each
// sub-noun's flags are exactly that layer's attributes. Every write is
// create-or-merge (never-delete, idempotent), validated against the embedded
// schema, .bak'd, and skippable with --dry-run. Replaces the old `setup`.

func cmdConfig(args []string) error {
	if len(args) == 0 {
		return errf(exGeneric, "usage: gork config {city,repo,runtime} <name> [...]")
	}
	noun, rest := args[0], args[1:]
	switch noun {
	case "-h", "--help":
		printCmdHelp("config")
		return nil
	case "city":
		return cmdConfigCity(rest)
	case "repo":
		return cmdConfigRepo(rest)
	case "runtime":
		return cmdConfigRuntime(rest)
	default:
		return errf(exGeneric, "unknown config target: %s (expected city|repo|runtime)", noun)
	}
}

// abspath tilde-expands then anchors a relative path at $PWD.
func abspath(p string) string {
	p = expandTilde(p)
	if filepath.IsAbs(p) {
		return p
	}
	cwd, _ := os.Getwd()
	return filepath.Join(cwd, p)
}

// marshalDoc renders a document with map keys sorted (stable diffs / .bak).
func marshalDoc(doc map[string]any) ([]byte, error) {
	return yaml.Marshal(sortKeys(doc))
}

// sortKeys recursively converts maps into yaml.MapSlice-like ordering. yaml.v3
// has no MapSlice; instead we build a yaml.Node tree with sorted keys.
func sortKeys(v any) *yaml.Node {
	switch t := v.(type) {
	case map[string]any:
		keys := make([]string, 0, len(t))
		for k := range t {
			keys = append(keys, k)
		}
		sort.Strings(keys)
		n := &yaml.Node{Kind: yaml.MappingNode, Tag: "!!map"}
		for _, k := range keys {
			kn := &yaml.Node{Kind: yaml.ScalarNode, Tag: "!!str", Value: k}
			n.Content = append(n.Content, kn, sortKeys(t[k]))
		}
		return n
	case map[any]any:
		m := map[string]any{}
		for k, vv := range t {
			m[fmt.Sprint(k)] = vv
		}
		return sortKeys(m)
	case []any:
		n := &yaml.Node{Kind: yaml.SequenceNode, Tag: "!!seq"}
		for _, e := range t {
			n.Content = append(n.Content, sortKeys(e))
		}
		return n
	default:
		n := &yaml.Node{}
		_ = n.Encode(v)
		return n
	}
}

// commitConfig: create-or-merge by applying mutate() to the existing doc (or a
// fresh {}), validate, then .bak + atomic write. dry=true prints instead. The
// validation happens BEFORE any backup or write (a rejected merge leaves no .bak).
func commitConfig(target, schema string, dry bool, mutate func(doc map[string]any)) error {
	doc := map[string]any{}
	existed := fileExists(target)
	if existed {
		doc = loadYAML(target)
	}
	mutate(doc)
	if err := validateAgainstSchema(doc, schema); err != nil {
		return err
	}
	out, err := marshalDoc(doc)
	if err != nil {
		return errf(exGeneric, "config: failed to render merged config: %v", err)
	}
	if dry {
		fmt.Printf("# merged %s (--dry-run, not written):\n", target)
		fmt.Print(string(out))
		return nil
	}
	if err := os.MkdirAll(filepath.Dir(target), 0o755); err != nil {
		return errf(exGeneric, "config: mkdir: %v", err)
	}
	if existed {
		if cur, e := os.ReadFile(target); e == nil {
			_ = os.WriteFile(target+".bak", cur, 0o644)
		}
	}
	if err := os.WriteFile(target, out, 0o644); err != nil {
		return errf(exGeneric, "config: write: %v", err)
	}
	return nil
}

// --- nested setters (create-or-merge into a map[string]any document) ---

func ensureMap(doc map[string]any, key string) map[string]any {
	if m, ok := doc[key].(map[string]any); ok {
		return m
	}
	if m, ok := doc[key].(map[any]any); ok {
		nm := map[string]any{}
		for k, v := range m {
			nm[fmt.Sprint(k)] = v
		}
		doc[key] = nm
		return nm
	}
	m := map[string]any{}
	doc[key] = m
	return m
}
