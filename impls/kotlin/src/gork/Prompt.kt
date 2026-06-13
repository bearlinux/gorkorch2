package gork

import java.io.File

object Prompt {
    fun envOr(k: String, def: String): String = System.getenv(k)?.takeIf { it.isNotEmpty() } ?: def
    fun fileExists(p: String): Boolean = File(p).let { it.exists() && it.isFile }

    fun layerPath(name: String, role: String, rolesDir: String, worktree: String): String = when (name) {
        "role" -> "$rolesDir/$role/agents.md"
        "repo" -> "$worktree/AGENTS.md"
        "user" -> { val p = Cfg.get("layer_files", "user"); if (p.isNotEmpty()) Cfg.expandTilde(p) else System.getenv("HOME") + "/.config/gork/user.agents.md" }
        "city" -> { val p = Cfg.get("layer_files", "city"); if (p.isNotEmpty()) Cfg.expandTilde(p) else envOr("GORK_CITY_DIR", ".") + "/city.agents.md" }
        else -> { val p = Cfg.get("layer_files", name); if (p.isNotEmpty()) Cfg.expandTilde(p) else "" }
    }

    // Per-role .roles.<role>.layers overrides global .layers (include by listing,
    // exclude by omitting). (SPEC §3.1 selection)
    fun layersFor(role: String): List<String> =
        Cfg.list("roles", role, "layers").ifEmpty { Cfg.list("layers") }

    fun composePlan(role: String, rolesDir: String, worktree: String): List<String> =
        layersFor(role).map { name ->
            val p = layerPath(name, role, rolesDir, worktree)
            if (p.isNotEmpty() && fileExists(p)) "    $name|$p|yes"
            else "    $name|${if (p.isEmpty()) "<none>" else p}|no"
        }

    fun composeString(role: String, rolesDir: String, worktree: String): String {
        val sb = StringBuilder()
        var first = true
        for (name in layersFor(role)) {
            val p = layerPath(name, role, rolesDir, worktree)
            if (p.isEmpty() || !fileExists(p)) continue
            if (!first) sb.append("\n")
            first = false
            sb.append(File(p).readText())
        }
        return sb.toString()
    }

    fun composePrompt(role: String, rolesDir: String, worktree: String, out: String) {
        File(out).parentFile?.mkdirs()
        File(out).writeText(composeString(role, rolesDir, worktree))
    }
}
