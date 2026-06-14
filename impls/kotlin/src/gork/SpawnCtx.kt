package gork

/**
 * Spawn-time context: ${var} interpolation, the effective runtime (the runtime
 * record merged with the role's runtime_overrides), and hook execution. (SPEC 2.1)
 */
class SpawnCtx(
    val ctx: Map<String, String>,
    val eff: Map<String, Any?>,
) {
    /** Effective-runtime scalar accessor (read the merged record). */
    fun rtGet(vararg keys: String): String = Cfg.scalar(navigate(eff, keys))

    /** Effective-runtime list accessor. */
    fun rtList(vararg keys: String): List<String> =
        (navigate(eff, keys) as? List<*>)?.map { Cfg.scalar(it) } ?: emptyList()

    fun rtNode(vararg keys: String): Any? = navigate(eff, keys)

    /** Effective-runtime .extra_env -> KEY=VALUE pairs (raw values, pre-interp). */
    fun rtEnvLines(): List<Pair<String, String>> =
        (eff["extra_env"] as? Map<*, *>)?.map { (k, v) -> Cfg.scalar(k) to Cfg.scalar(v) } ?: emptyList()

    /** Look up an interpolation var: documented scalar (ctx) first, then a real env var. */
    private fun lookup(name: String): String? {
        ctx[name]?.let { return it }
        return System.getenv(name)
    }

    /**
     * Interpolate ${var} in [s] from the spawn context. $$ -> literal $, $${ ->
     * literal ${. An unknown ${var} aborts the spawn (exit 2). (SPEC 2.1)
     */
    fun interp(s: String): String {
        val out = StringBuilder()
        var i = 0
        val n = s.length
        while (i < n) {
            val ch = s[i]
            if (ch == '$') {
                val nx = if (i + 1 < n) s[i + 1] else 'x'
                if (nx == '$') { out.append('$'); i += 2; continue }
                if (nx == '{') {
                    val end = s.indexOf('}', i + 2)
                    if (end < 0) throw ExitException(EX_GENERIC, "unterminated \${ in: $s")
                    val name = s.substring(i + 2, end)
                    val v = lookup(name) ?: throw ExitException(EX_GENERIC, "unknown \${$name} in: $s")
                    out.append(v); i = end + 1; continue
                }
                out.append('$'); i += 1; continue
            }
            out.append(ch); i += 1
        }
        return out.toString()
    }

    companion object {
        @Suppress("UNCHECKED_CAST")
        private fun navigate(root: Map<String, Any?>, keys: Array<out String>): Any? {
            var cur: Any? = root
            for (k in keys) {
                val m = cur as? Map<*, *> ?: return null
                cur = m[k]
            }
            return cur
        }

        /**
         * Compute the effective runtime record (the runtime merged with the role's
         * runtime_overrides): scalars/lists replace, maps (extra_env) shallow-merge.
         * (SPEC 2.1)
         */
        @Suppress("UNCHECKED_CAST")
        fun effectiveRuntime(runtime: String, role: String): Map<String, Any?> {
            val base = (Cfg.node("runtimes", runtime) as? Map<String, Any?>) ?: emptyMap()
            val over = (Cfg.node("roles", role, "runtime_overrides") as? Map<String, Any?>) ?: emptyMap()
            val out = LinkedHashMap<String, Any?>(base)
            for ((k, v) in over) {
                val b = out[k]
                if (b is Map<*, *> && v is Map<*, *>) {
                    val merged = LinkedHashMap<Any?, Any?>(b as Map<Any?, Any?>)
                    merged.putAll(v as Map<Any?, Any?>)
                    out[k] = merged
                } else {
                    out[k] = v
                }
            }
            return out
        }
    }
}
