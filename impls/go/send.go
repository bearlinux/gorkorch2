package main

import "strings"

func cmdSend(args []string) error {
	force := false
	var pos []string
	for i := 0; i < len(args); i++ {
		a := args[i]
		switch {
		case a == "--force-mid-turn":
			force = true
		case a == "--":
			pos = append(pos, args[i+1:]...)
			i = len(args)
		case strings.HasPrefix(a, "-"):
			return errf(exGeneric, "unknown send option: %s", a)
		default:
			pos = append(pos, a)
		}
	}
	if len(pos) < 2 || pos[0] == "" || pos[1] == "" {
		return errf(exGeneric, "usage: gork send <session> <text>")
	}
	session, text := pos[0], pos[1]

	win, code := resolveWindow(session)
	if code != 0 {
		return errf(exNotFound, "session not found or ambiguous: %s", session)
	}

	cfg := loadConfig()
	role, _ := parseSession(win)
	runtime := cfg.get("roles", role, "runtime")
	if runtime == "" {
		runtime = cfg.get("default_runtime")
	}

	if !force && paneState(win, runtime, cfg) == "running" {
		snip := strings.ReplaceAll(capturePane(win), "\n", " ")
		if len(snip) > 80 {
			snip = snip[len(snip)-80:]
		}
		return errf(exRefused, "refused: %s is mid-turn (%s); use --force-mid-turn", win, strings.TrimSpace(snip))
	}
	pasteInject(win, text)
	return nil
}
