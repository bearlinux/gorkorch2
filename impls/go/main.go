package main

import (
	"fmt"
	"os"
)

const usage = "usage: gork {spawn,send,list,kill,close,usage,watch,whoami,config} ..."

func main() {
	args := os.Args[1:]
	if len(args) == 0 {
		fmt.Fprintln(os.Stderr, usage)
		os.Exit(exGeneric)
	}
	cmd, rest := args[0], args[1:]
	// Explicit help is a success facility (stdout, exit 0), not an error. A help
	// flag right after a known command short-circuits before the command runs.
	if isHelpFlag(cmd) {
		printTopHelp()
		os.Exit(exOK)
	}
	if _, known := cmdHelp[cmd]; known && len(rest) > 0 && isHelpFlag(rest[0]) {
		printCmdHelp(cmd)
		os.Exit(exOK)
	}
	var err error
	switch cmd {
	case "spawn":
		err = cmdSpawn(rest)
	case "list":
		err = cmdList(rest)
	case "send":
		err = cmdSend(rest)
	case "kill":
		err = cmdKill(rest)
	case "close":
		err = cmdClose(rest)
	case "usage":
		err = cmdUsage(rest)
	case "watch":
		err = cmdWatch(rest)
	case "whoami":
		err = cmdWhoami(rest)
	case "config":
		err = cmdConfig(rest)
	default:
		fmt.Fprintf(os.Stderr, "gork: unknown command: %s\n", cmd)
		os.Exit(exGeneric)
	}
	if err != nil {
		if ee, ok := err.(*exitErr); ok {
			warn("%s", ee.msg)
			os.Exit(ee.code)
		}
		warn("%s", err.Error())
		os.Exit(exGeneric)
	}
}
