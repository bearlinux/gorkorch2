package gork

import java.io.File

/** Runtime adapter. Resolved by name to a singleton (no reflection). */
interface Adapter {
    fun promptPath(worktree: String): String
    fun buildArgv(session: String, prompt: String, model: String): List<String>
    fun writePrompt(role: String, rolesDir: String, worktree: String, path: String) =
        Prompt.composePrompt(role, rolesDir, worktree, path)
    fun env(): List<String> = emptyList()
    fun postSpawn(session: String, worktree: String) {}
    fun waitInputReady(session: String) {}   // §358 (cursor overrides)

    companion object {
        fun forName(name: String): Adapter = when (name) {
            "claude-code" -> Cc
            "cursor" -> Cursor
            "opencode" -> Opencode
            // §349: a non-built-in runtime is allowed if defined in config (bin present).
            else -> if (Cfg.get("runtimes", name, "bin").isNotEmpty()) Generic(name)
                    else throw ExitException(EX_GENERIC, "unknown runtime: $name")
        }
    }
}

// No ~/.claude.json mutation (removed from SPEC); trust is in-pane (postSpawn).
object Cc : Adapter {
    override fun promptPath(worktree: String) = "$worktree/.gorkorch/.spawn/system-prompt.md"
    override fun buildArgv(session: String, prompt: String, model: String): List<String> {
        val bin = Cfg.get("runtimes", "claude-code", "bin").ifEmpty { "claude" }
        val a = mutableListOf(bin, "--dangerously-skip-permissions", "--disallowedTools", "AskUserQuestion")
        Cfg.get("runtimes", "claude-code", "settings").takeIf { it.isNotEmpty() }?.let { a.add("--settings"); a.add(Cfg.expandTilde(it)) }
        a.add("--name"); a.add(session); a.add("--append-system-prompt-file"); a.add(prompt)
        for (x in Cfg.list("runtimes", "claude-code", "extra_args")) if (x.isNotEmpty()) a.add(x)   // §353
        if (model.isNotEmpty()) { a.add("--model"); a.add(model) }
        return a
    }
    override fun env() = listOf("CLAUDE_CODE_ENABLE_PROMPT_SUGGESTION=false")
    override fun postSpawn(session: String, worktree: String) {
        val timeout = System.getenv("GORK_AUTOACCEPT_TIMEOUT")?.toIntOrNull() ?: 15
        for (n in 0 until timeout * 5) {
            val cap = Tmux.capture(session)
            if (cap.contains("bypass permissions") || cap.contains("Bypass Permissions") || cap.contains("Do you want to proceed")) {
                Tmux.t("send-keys", "-t", session, "2", "Enter"); return
            }
            Thread.sleep(200)
        }
        System.err.println("gork: claude bypass-permissions dialog not seen within ${timeout}s (continuing)")
    }
}

object Cursor : Adapter {
    override fun promptPath(worktree: String) = "$worktree/.cursor/rules/role.md"
    override fun writePrompt(role: String, rolesDir: String, worktree: String, path: String) {
        File(path).parentFile?.mkdirs()
        File(path).writeText("---\nalwaysApply: true\n---\n\n" + Prompt.composeString(role, rolesDir, worktree))
    }
    override fun buildArgv(session: String, prompt: String, model: String): List<String> {
        val bin = Cfg.get("runtimes", "cursor", "bin").ifEmpty { "cursor-agent" }
        val a = mutableListOf(bin)
        if (model.isNotEmpty()) { a.add("--model"); a.add(model) }
        return a
    }
    override fun postSpawn(session: String, worktree: String) {
        val root = Prompt.envOr("GORK_CURSOR_ROOT", System.getenv("HOME") + "/.cursor")
        val san = worktree.replace('/', '_').replace(' ', '_')
        try { File("$root/projects/$san").mkdirs(); File("$root/projects/$san/.workspace-trusted").writeText("") } catch (e: Exception) {}
    }
    override fun waitInputReady(session: String) {   // §358
        val pats = Cfg.list("runtimes", "cursor", "input_ready_patterns")
        if (pats.isEmpty()) return
        val timeout = System.getenv("GORK_INPUT_WAIT_TIMEOUT")?.toIntOrNull() ?: 45
        for (n in 0 until timeout * 5) {
            val cap = Tmux.capture(session)
            if (pats.any { it.isNotEmpty() && cap.contains(it) }) return
            Thread.sleep(200)
        }
    }
}

// §349: a runtime defined entirely in config (.runtimes.<name>.{bin,args,prompt_file}).
class Generic(private val name: String) : Adapter {
    override fun promptPath(worktree: String): String {
        val pf = Cfg.get("runtimes", name, "prompt_file").ifEmpty { ".gorkorch/.spawn/system-prompt.md" }
        return "$worktree/$pf"
    }
    override fun buildArgv(session: String, prompt: String, model: String): List<String> {
        val a = mutableListOf(Cfg.get("runtimes", name, "bin"))
        for (x in Cfg.list("runtimes", name, "args")) if (x.isNotEmpty()) a.add(x)
        if (model.isNotEmpty()) { a.add("--model"); a.add(model) }
        return a
    }
}

object Opencode : Adapter {
    override fun promptPath(worktree: String): String {
        val role = File(worktree).name.substringBefore("_")
        return "$worktree/.opencode/agents/$role.md"
    }
    override fun writePrompt(role: String, rolesDir: String, worktree: String, path: String) {
        File(path).parentFile?.mkdirs()
        File(path).writeText(Prompt.composeString(role, rolesDir, worktree))
        File("$worktree/opencode.json").writeText("{\n  \"permission\": { \"question\": \"deny\" },\n  \"external_directory\": []\n}\n")
    }
    override fun buildArgv(session: String, prompt: String, model: String): List<String> {
        val bin = Cfg.get("runtimes", "opencode", "bin").ifEmpty { "opencode" }
        val role = session.substringBefore("_")
        val a = mutableListOf(bin, "--agent", role)
        if (model.isNotEmpty()) { a.add("--model"); a.add(model) }
        return a
    }
}
