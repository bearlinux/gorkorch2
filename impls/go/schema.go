package main

import (
	"bytes"
	"fmt"
	"os"
	"sort"
	"strings"

	"github.com/santhosh-tekuri/jsonschema/v5"
)

// validateAgainstSchema validates a parsed config document against the embedded
// draft-07 schema named by base (e.g. "city.schema.json"). The embedded schema
// tree is materialized into impls/go/embedded by build.sh. Returns nil when
// valid; an error (exit 2) when invalid. If the schema can't be loaded (e.g. a
// bare `go build` without build.sh embeds nothing), validation is skipped.
func validateAgainstSchema(doc map[string]any, base string) error {
	data, err := embedded.ReadFile("embedded/schema/" + base)
	if err != nil {
		warn("schema not found; skipping schema validation")
		return nil
	}
	compiler := jsonschema.NewCompiler()
	compiler.Draft = jsonschema.Draft7
	if err := compiler.AddResource(base, bytes.NewReader(data)); err != nil {
		warn("schema not loadable; skipping schema validation")
		return nil
	}
	sch, err := compiler.Compile(base)
	if err != nil {
		warn("schema not compilable; skipping schema validation")
		return nil
	}
	// jsonschema validates Go values produced by encoding/json (map[string]any,
	// []any, float64, string, bool, nil). YAML-parsed docs use map[string]any but
	// may carry int / map[any]any from yaml.v3 — normalize first.
	norm := normalizeForJSON(doc)
	if err := sch.Validate(norm); err != nil {
		if ve, ok := err.(*jsonschema.ValidationError); ok {
			for _, line := range flattenValidationError(ve) {
				fmt.Fprintln(os.Stderr, line)
			}
		}
		return errf(exGeneric, "config: merged config is schema-invalid (not written)")
	}
	return nil
}

// flattenValidationError renders the leaf causes of a validation failure as
// "config: schema: <loc>: <msg>" lines (capped, sorted, like the bash impl).
func flattenValidationError(ve *jsonschema.ValidationError) []string {
	var leaves []*jsonschema.ValidationError
	var walk func(e *jsonschema.ValidationError)
	walk = func(e *jsonschema.ValidationError) {
		if len(e.Causes) == 0 {
			leaves = append(leaves, e)
			return
		}
		for _, c := range e.Causes {
			walk(c)
		}
	}
	walk(ve)
	out := make([]string, 0, len(leaves))
	for _, e := range leaves {
		loc := strings.TrimPrefix(e.InstanceLocation, "/")
		if loc == "" {
			loc = "(root)"
		}
		out = append(out, fmt.Sprintf("config: schema: %s: %s", loc, e.Message))
	}
	sort.Strings(out)
	if len(out) > 5 {
		out = out[:5]
	}
	return out
}

// normalizeForJSON converts a yaml.v3-decoded value into the shape jsonschema
// expects (map[string]any keys, []any, JSON-number-friendly scalars).
func normalizeForJSON(v any) any {
	switch t := v.(type) {
	case map[string]any:
		m := make(map[string]any, len(t))
		for k, vv := range t {
			m[k] = normalizeForJSON(vv)
		}
		return m
	case map[any]any:
		m := make(map[string]any, len(t))
		for k, vv := range t {
			m[fmt.Sprint(k)] = normalizeForJSON(vv)
		}
		return m
	case []any:
		s := make([]any, len(t))
		for i, e := range t {
			s[i] = normalizeForJSON(e)
		}
		return s
	case int:
		return float64(t)
	case int64:
		return float64(t)
	default:
		return v
	}
}
