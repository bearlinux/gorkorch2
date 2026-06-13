package main

import "strings"

// role names MUST NOT contain '_'; slug is unrestricted; parse on the FIRST '_'.
func normalizeSlug(role, slug string) string { return strings.TrimPrefix(slug, role+"_") }
func sessionName(role, slug string) string   { return role + "_" + slug }

func parseSession(s string) (role, slug string) {
	if i := strings.Index(s, "_"); i >= 0 {
		return s[:i], s[i+1:]
	}
	return s, ""
}
