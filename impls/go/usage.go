package main

import (
	"fmt"
	"os"
	"regexp"
	"strconv"
	"time"
)

func cmdUsage(args []string) error {
	timeout := 10
	for i := 0; i < len(args); i++ {
		if args[i] == "--timeout" && i+1 < len(args) {
			i++
			timeout, _ = strconv.Atoi(args[i])
		}
	}
	cfg := loadConfig()
	bin := cfg.get("runtimes", "claude-code", "bin")
	if bin == "" {
		bin = "claude"
	}
	ensureSession()
	w := fmt.Sprintf("_usage_probe_%d", os.Getpid())
	if err := tCmd("new-window", "-d", "-t", city(), "-n", w, bin+" usage").Run(); err != nil {
		return errf(exRefused, "couldn't launch claude for /usage probe")
	}
	cap := ""
	for i := 0; i < timeout*5; i++ {
		cap = capturePane(w)
		if containsAny(cap, "5-hour", "5h") {
			break
		}
		time.Sleep(200 * time.Millisecond)
	}
	cap = capturePane(w)
	killWindow(w)
	if cap == "" {
		return errf(exRefused, "couldn't reach Claude (no /usage output)")
	}
	five := pct(cap, `5-?h(?:our)?`)
	week := pct(cap, `[Ww]eek(?:ly)?`)
	if five < 0 || week < 0 {
		return errf(exGeneric, "/usage format not recognized")
	}
	fmt.Printf("{\"five_hour_remaining_pct\":%d,\"weekly_remaining_pct\":%d}\n", five, week)
	return nil
}

func pct(s, prefix string) int {
	m := regexp.MustCompile(prefix + `[^%]*?(\d+)%`).FindStringSubmatch(s)
	if m == nil {
		return -1
	}
	n, _ := strconv.Atoi(m[1])
	return n
}
