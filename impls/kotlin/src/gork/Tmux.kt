package gork

object Tmux {
    private fun socket(): String = System.getenv("GORK_TMUX_SOCKET")?.takeIf { it.isNotEmpty() } ?: "default"

    fun t(vararg args: String): Proc = sh(listOf("tmux", "-L", socket()) + args.toList())

    fun city(): String = System.getenv("GORK_CITY")?.takeIf { it.isNotEmpty() } ?: Cfg.get("city")

    fun listWindowsRaw(): String =
        t("list-windows", "-t", city(), "-F", "#{window_index}|#{window_name}|#{pane_pid}").out

    // Plain tmux (in-pane $TMUX points at the right server regardless of socket).
    fun paneWindowName(): String? {
        val pane = System.getenv("TMUX_PANE")?.takeIf { it.isNotEmpty() } ?: return null
        val p = sh(listOf("tmux", "display-message", "-p", "-t", pane, "#{window_name}"))
        if (p.rc != 0) return null
        return p.out.trim().takeIf { it.isNotEmpty() }
    }

    fun ensureSession() {
        if (t("has-session", "-t", city()).rc != 0) t("new-session", "-d", "-s", city(), "-n", "_placeholder")
    }

    fun windowExists(name: String): Boolean =
        t("list-windows", "-t", city(), "-F", "#{window_name}").out.split("\n").any { it == name }

    data class WinResolve(val name: String?, val code: Int)

    fun resolveWindow(q: String): WinResolve {
        val m = t("list-windows", "-t", city(), "-F", "#{window_name}").out.split("\n").filter { it == q }
        return when {
            m.isEmpty() -> WinResolve(null, EX_NOTFOUND)
            m.size > 1 -> WinResolve(null, EX_REFUSED)
            else -> WinResolve(m[0], 0)
        }
    }

    fun capture(target: String): String = t("capture-pane", "-t", target, "-p").out

    fun pasteInject(target: String, text: String) {
        t("send-keys", "-t", target, "-l", "--", text)
        Thread.sleep(50)
        t("send-keys", "-t", target, "Enter")
    }

    fun killWindow(name: String) { t("kill-window", "-t", name) }

    fun shQuote(s: String): String = if (s.isEmpty()) "''" else "'" + s.replace("'", "'\\''") + "'"
    fun shJoin(argv: List<String>): String = argv.joinToString(" ") { shQuote(it) }

    fun newWindow(name: String, cwd: String, env: List<String>, argv: List<String>) {
        val args = mutableListOf("new-window", "-d", "-t", city(), "-n", name, "-c", cwd)
        for (e in env) { args.add("-e"); args.add(e) }
        args.add(shJoin(argv))
        val full = listOf("tmux", "-L", socket()) + args
        val total = full.sumOf { it.length + 1 }
        if (total > 8192) throw ExitException(EX_GENERIC, "tmux new-window command too long ($total bytes); reduce env/args")
        sh(full)
    }
}
