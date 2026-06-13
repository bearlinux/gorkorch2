package gork

import org.yaml.snakeyaml.Yaml
import java.io.File

/** YAML config parsed with embedded SnakeYAML (no runtime yq dependency). */
object Cfg {
    private val raw: Map<String, Any?> by lazy {
        val path = System.getenv("GORK_CONFIG")?.takeIf { it.isNotEmpty() }
            ?: (System.getenv("HOME") + "/.config/gork/city.yaml")
        try {
            @Suppress("UNCHECKED_CAST")
            (Yaml().load<Any?>(File(path).readText()) as? Map<String, Any?>) ?: emptyMap()
        } catch (e: Exception) {
            emptyMap()
        }
    }

    private fun navigate(keys: Array<out String>): Any? {
        var cur: Any? = raw
        for (k in keys) {
            val m = cur as? Map<*, *> ?: return null
            cur = m[k]
        }
        return cur
    }

    private fun scalar(v: Any?): String = when (v) {
        null -> ""
        is Boolean -> if (v) "true" else "false"
        else -> v.toString()
    }

    fun get(vararg keys: String): String = scalar(navigate(keys))

    fun list(vararg keys: String): List<String> =
        (navigate(keys) as? List<*>)?.map { scalar(it) } ?: emptyList()

    fun resolve(cli: String, def: String, vararg keys: String): String {
        if (cli.isNotEmpty()) return cli
        val v = get(*keys)
        return if (v.isEmpty()) def else v
    }

    // §344: navigate to a map and return KEY=VALUE lines.
    fun envLines(vararg keys: String): List<String> =
        (navigate(keys) as? Map<*, *>)?.map { (k, v) -> "$k=${scalar(v)}" } ?: emptyList()

    fun expandTilde(p: String?): String = when {
        p == null -> ""
        p.startsWith("~") -> System.getenv("HOME") + p.substring(1)
        else -> p
    }
}
