package main

import (
	"fmt"
	"os"
)

const usage = "usage: gork {spawn,send,list,kill,close,usage,watch,whoami,setup} ..."

func main() {
	args := os.Args[1:]
	if len(args) == 0 {
		fmt.Fprintln(os.Stderr, usage)
		os.Exit(exGeneric)
	}
	cmd, rest := args[0], args[1:]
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
	case "setup":
		err = cmdSetup(rest)
	case "-h", "--help":
		fmt.Fprintln(os.Stderr, usage)
		os.Exit(exGeneric)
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
