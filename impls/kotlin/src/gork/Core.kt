package gork

const val EX_OK = 0
const val EX_GENERIC = 2
const val EX_REFUSED = 3
const val EX_NOTFOUND = 4
const val EX_DRIFT = 5

/** Carries the command-contract exit code up to main(). */
class ExitException(val code: Int, msg: String) : RuntimeException(msg)

fun jsonEscape(s: String): String = s.replace("\\", "\\\\").replace("\"", "\\\"")

data class Proc(val out: String, val rc: Int)

/** Run argv; return stdout + exit code. Child stderr is discarded (like 2>/dev/null). */
fun sh(argv: List<String>): Proc = try {
    val p = ProcessBuilder(argv).redirectError(ProcessBuilder.Redirect.DISCARD).start()
    val out = p.inputStream.readBytes().toString(Charsets.UTF_8)
    Proc(out, p.waitFor())
} catch (e: Exception) {
    Proc("", -1)
}

fun shOut(vararg argv: String): String = sh(argv.toList()).out

fun warn(msg: String) = System.err.println("gork: $msg")
