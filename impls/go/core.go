package main

import (
	"fmt"
	"os"
	"os/exec"
	"strings"
)

const (
	exOK       = 0
	exGeneric  = 2
	exRefused  = 3
	exNotFound = 4
	exDrift    = 5
)

// exitErr carries the command-contract exit code up to main.
type exitErr struct {
	code int
	msg  string
}

func (e *exitErr) Error() string { return e.msg }

func errf(code int, format string, a ...any) *exitErr {
	return &exitErr{code: code, msg: fmt.Sprintf(format, a...)}
}

func warn(format string, a ...any) { fmt.Fprintf(os.Stderr, "gork: "+format+"\n", a...) }

// jsonEscape: minimal string escaping for hand-built JSON (backslash + quote).
func jsonEscape(s string) string {
	s = strings.ReplaceAll(s, `\`, `\\`)
	s = strings.ReplaceAll(s, `"`, `\"`)
	return s
}

// run executes a command and returns its stdout; stderr is dropped.
func run(name string, args ...string) (string, error) {
	out, err := exec.Command(name, args...).Output()
	return string(out), err
}
