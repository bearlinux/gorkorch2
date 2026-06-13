package main

import "strings"

// paneState returns "running" (mid-turn) or "idle". Idle patterns win over
// mid-turn (end-of-turn footers read idle even if a verb appears earlier).
func paneState(session, runtime string, cfg *config) string {
	if runtime == "" {
		runtime = cfg.get("default_runtime")
	}
	cap := capturePane(session)
	if strings.TrimSpace(cap) == "" {
		return "idle"
	}
	// Background-shell work (e.g. cursor) overrides an idle-looking prompt. (§374)
	for _, p := range cfg.list("runtimes", runtime, "background_patterns") {
		if p != "" && strings.Contains(cap, p) {
			return "running"
		}
	}
	for _, p := range cfg.list("runtimes", runtime, "idle_patterns") {
		if p != "" && strings.Contains(cap, p) {
			return "idle"
		}
	}
	for _, p := range cfg.list("runtimes", runtime, "midturn_patterns") {
		if p != "" && strings.Contains(cap, p) {
			return "running"
		}
	}
	return "idle"
}
