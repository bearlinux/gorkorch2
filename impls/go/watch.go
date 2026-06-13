package main

import (
	"strconv"
	"strings"
	"time"
)

func cmdWatch(args []string) error {
	interval := 5.0
	threshold := 3
	reap := false
	win := ""
	for i := 0; i < len(args); i++ {
		switch args[i] {
		case "--interval":
			if i+1 < len(args) {
				i++
				interval, _ = strconv.ParseFloat(args[i], 64)
			}
		case "--idle-threshold":
			if i+1 < len(args) {
				i++
				threshold, _ = strconv.Atoi(args[i])
			}
		case "--reap":
			reap = true
		default:
			if strings.HasPrefix(args[i], "-") {
				return errf(exGeneric, "unknown watch option: %s", args[i])
			}
			win = args[i]
		}
	}
	if win == "" {
		return errf(exGeneric, "usage: gork watch <window>")
	}
	if !windowExists(win) {
		return errf(exNotFound, "window not found at first poll: %s", win)
	}

	cfg := loadConfig()
	role, _ := parseSession(win)
	runtime := cfg.get("roles", role, "runtime")
	if runtime == "" {
		runtime = cfg.get("default_runtime")
	}

	idle := 0
	for {
		if !windowExists(win) {
			return nil
		}
		if paneState(win, runtime, cfg) == "idle" {
			idle++
		} else {
			idle = 0
		}
		if reap && idle >= threshold {
			return cmdClose([]string{win})
		}
		time.Sleep(time.Duration(interval * float64(time.Second)))
	}
}
