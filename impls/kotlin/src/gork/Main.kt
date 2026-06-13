package gork

import kotlin.system.exitProcess

private const val USAGE = "usage: gork {spawn,send,list,kill,close,usage,watch,whoami,setup} ..."

fun main(args: Array<String>) {
    try {
        if (args.isEmpty()) { System.err.println(USAGE); exitProcess(EX_GENERIC) }
        val rest = args.drop(1).toTypedArray()
        when (args[0]) {
            "spawn" -> cmdSpawn(rest)
            "list" -> cmdList(rest)
            "send" -> cmdSend(rest)
            "kill" -> cmdKill(rest)
            "close" -> cmdClose(rest)
            "usage" -> cmdUsage(rest)
            "watch" -> cmdWatch(rest)
            "whoami" -> cmdWhoami(rest)
            "setup" -> cmdSetup(rest)
            "-h", "--help" -> { System.err.println(USAGE); exitProcess(EX_GENERIC) }
            else -> { System.err.println("gork: unknown command: ${args[0]}"); exitProcess(EX_GENERIC) }
        }
    } catch (e: ExitException) {
        System.err.println("gork: ${e.message}")
        exitProcess(e.code)
    }
}
