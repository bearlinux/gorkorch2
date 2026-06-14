package gork

import kotlin.system.exitProcess

private const val USAGE = "usage: gork {spawn,send,list,kill,close,usage,watch,whoami,config} ..."

fun main(args: Array<String>) {
    // The bundled json-schema-validator pulls in slf4j-api with no backend; quiet
    // its one-time "No SLF4J providers were found" stderr notice (we log nothing).
    System.setProperty("slf4j.internal.verbosity", "ERROR")
    try {
        if (args.isEmpty()) { System.err.println(USAGE); exitProcess(EX_GENERIC) }
        val cmd = args[0]
        val rest = args.drop(1).toTypedArray()
        // Explicit help is a success facility (stdout, exit 0), not an error. A help
        // flag right after a known command short-circuits before the command runs.
        if (Help.isFlag(cmd)) { print(Help.TOP); exitProcess(EX_OK) }
        if (Help.known(cmd) && rest.isNotEmpty() && Help.isFlag(rest[0])) { print(Help.forCmd(cmd)); exitProcess(EX_OK) }
        when (cmd) {
            "spawn" -> cmdSpawn(rest)
            "list" -> cmdList(rest)
            "send" -> cmdSend(rest)
            "kill" -> cmdKill(rest)
            "close" -> cmdClose(rest)
            "usage" -> cmdUsage(rest)
            "watch" -> cmdWatch(rest)
            "whoami" -> cmdWhoami(rest)
            "config" -> Config.run(rest)
            else -> { System.err.println("gork: unknown command: $cmd"); exitProcess(EX_GENERIC) }
        }
    } catch (e: ExitException) {
        System.err.println("gork: ${e.message}")
        exitProcess(e.code)
    }
}
