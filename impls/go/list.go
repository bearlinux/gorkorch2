package main

import (
	"fmt"
	"strings"
)

func cmdList(args []string) error {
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

	sess := city()
	rows := strings.Split(listWindowsRaw(), "\n")

	if output == "json" {
		var items []string
		for _, line := range rows {
			if strings.TrimSpace(line) == "" {
				continue
			}
			f := strings.SplitN(line, "|", 3)
			if len(f) < 3 || f[1] == "_placeholder" {
				continue
			}
			items = append(items, fmt.Sprintf(`{"index":%s,"name":"%s","pid":%s}`, f[0], jsonEscape(f[1]), f[2]))
		}
		fmt.Printf("{\"session\":\"%s\",\"windows\":[%s]}\n", jsonEscape(sess), strings.Join(items, ","))
		return nil
	}

	fmt.Printf("session: %s\n", sess)
	for _, line := range rows {
		if strings.TrimSpace(line) == "" {
			continue
		}
		f := strings.SplitN(line, "|", 3)
		if len(f) < 3 || f[1] == "_placeholder" {
			continue
		}
		fmt.Printf("  %-3s %-24s (pid %s)\n", f[0], f[1], f[2])
	}
	return nil
}
