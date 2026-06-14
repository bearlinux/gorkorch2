package gork

import java.io.File

/**
 * Per-runtime hooks (pre_spawn_hook / pre_runtime_hook), read from the effective
 * runtime record. A hook is a bare string (run via `bash -c`) or a {script, args}
 * map (exec'd with ${var}-interpolated args). Identity env is exported. (SPEC §2.1)
 */
object Hook {
    /** Identity env exported to every hook. */
    private fun identityEnv(pb: ProcessBuilder, ident: Map<String, String>) {
        for ((k, v) in ident) pb.environment()[k] = v
    }

    /** A one-line display of a hook (script + interpolated args) for --dry-run. */
    fun display(sc: SpawnCtx, key: String): String {
        return when (val node = sc.rtNode(key)) {
            is String -> node
            is Map<*, *> -> {
                val script = (node["script"] as? String) ?: ""
                val sb = StringBuilder(script)
                (node["args"] as? List<*>)?.forEach { a ->
                    val s = Cfg.scalar(a)
                    if (s.isNotEmpty()) { sb.append(' '); sb.append(sc.interp(s)) }
                }
                sb.toString()
            }
            else -> ""
        }
    }

    /**
     * Run a hook from the effective runtime. Returns the hook's exit status (0 if
     * the hook is absent/empty). Identity env is exported; {script,args} args are
     * ${var}-interpolated.
     */
    fun run(sc: SpawnCtx, key: String, cwd: String, ident: Map<String, String>): Int {
        when (val node = sc.rtNode(key)) {
            is String -> {
                if (node.isEmpty()) return 0
                val pb = ProcessBuilder("bash", "-c", node).redirectErrorStream(true)
                pb.directory(File(cwd).takeIf { it.isDirectory } ?: File("/"))
                identityEnv(pb, ident)
                val p = pb.start(); p.inputStream.readBytes()
                return p.waitFor()
            }
            is Map<*, *> -> {
                var script = (node["script"] as? String) ?: ""
                if (script.isEmpty()) return 0
                script = Cfg.expandTilde(script)
                val argv = mutableListOf(script)
                (node["args"] as? List<*>)?.forEach { a -> argv.add(sc.interp(Cfg.scalar(a))) }
                val pb = ProcessBuilder(argv).redirectErrorStream(true)
                pb.directory(File(cwd).takeIf { it.isDirectory } ?: File("/"))
                identityEnv(pb, ident)
                val p = pb.start(); p.inputStream.readBytes()
                return p.waitFor()
            }
            else -> return 0
        }
    }
}
