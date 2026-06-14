package gork

import java.io.File

object Prompt {
    fun envOr(k: String, def: String): String = System.getenv(k)?.takeIf { it.isNotEmpty() } ?: def
    fun fileExists(p: String): Boolean = File(p).let { it.exists() && it.isFile }

    /** Find an explicit .layer_files entry by name. */
    @Suppress("UNCHECKED_CAST")
    private fun layerEntry(name: String): Map<String, Any?>? =
        (Cfg.node("layer_files") as? List<*>)
            ?.mapNotNull { it as? Map<String, Any?> }
            ?.firstOrNull { (it["name"] as? String) == name }

    /**
     * Resolve a layer name to a single file path (which may not exist). An explicit
     * .layer_files entry {name, path, relative_to?} overrides the built-in location:
     * path is used as-is when absolute (/... or ~/...), else resolved against
     * relative_to (worktree|city_dir|role_dir|home|cwd). (SPEC §3.2)
     */
    fun layerPath(name: String, role: String, rolesDir: String, worktree: String): String {
        val entry = layerEntry(name)
        if (entry != null) {
            val p = (entry["path"] as? String) ?: ""
            if (p.isNotEmpty()) {
                if (p.startsWith("/") || p.startsWith("~")) return Cfg.expandTilde(p)
                val base = when (entry["relative_to"] as? String) {
                    "worktree" -> worktree
                    "city_dir" -> Cfg.cityDir()
                    "role_dir" -> "$rolesDir/$role"
                    "home" -> System.getenv("HOME") ?: ""
                    else -> System.getProperty("user.dir")   // cwd (and schema-guarded default)
                }
                return "$base/$p"
            }
        }
        return when (name) {
            "role" -> "$rolesDir/$role/agents.md"
            "repo" -> "$worktree/AGENTS.md"
            "user" -> (envOr("XDG_CONFIG_HOME", (System.getenv("HOME") ?: "") + "/.config")) + "/gork/user.agents.md"
            "city" -> Cfg.cityDir() + "/city.agents.md"
            else -> ""   // custom layer with no entry -> skipped
        }
    }

    // Per-role .roles.<role>.layers overrides global .layers (include by listing,
    // exclude by omitting). (SPEC §3.1 selection)
    fun layersFor(role: String): List<String> =
        Cfg.list("roles", role, "layers").ifEmpty { Cfg.list("layers") }

    fun composePlan(role: String, rolesDir: String, worktree: String): List<String> =
        layersFor(role).filter { it.isNotEmpty() }.map { name ->
            val p = layerPath(name, role, rolesDir, worktree)
            if (p.isNotEmpty() && fileExists(p)) "    $name|$p|yes"
            else "    $name|${if (p.isEmpty()) "<none>" else p}|no"
        }

    fun composeString(role: String, rolesDir: String, worktree: String): String {
        val sb = StringBuilder()
        var first = true
        for (name in layersFor(role)) {
            if (name.isEmpty()) continue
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
