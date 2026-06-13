package main

import (
	"fmt"
	"os"
	"strings"
)

func cmdWhoami(args []string) error {
	output := "table"
	for i := 0; i < len(args); i++ {
		switch {
		case args[i] == "--output" && i+1 < len(args):
			output = args[i+1]
			i++
		case strings.HasPrefix(args[i], "--output="):
			output = strings.TrimPrefix(args[i], "--output=")
		}
	}

	var role, slug, session, cty string
	if os.Getenv("AGENT_ROLE") != "" && os.Getenv("AGENT_SLUG") != "" {
		role, slug = os.Getenv("AGENT_ROLE"), os.Getenv("AGENT_SLUG")
		session = os.Getenv("AGENT_SESSION")
		if session == "" {
			session = sessionName(role, slug)
		}
		cty = os.Getenv("AGENT_CITY")
	} else {
		w, ok := paneWindowName()
		if !ok || !strings.Contains(w, "_") {
			return errf(exNotFound, "not inside a managed agent window")
		}
		role, slug = parseSession(w)
		session = w
		cty = city()
	}

	if output == "json" {
		fmt.Printf("{\"role\":\"%s\",\"slug\":\"%s\",\"session\":\"%s\",\"city\":\"%s\"}\n",
			jsonEscape(role), jsonEscape(slug), jsonEscape(session), jsonEscape(cty))
	} else {
		fmt.Printf("role=%s slug=%s session=%s city=%s\n", role, slug, session, cty)
	}
	return nil
}
