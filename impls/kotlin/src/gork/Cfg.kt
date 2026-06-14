package gork

import org.yaml.snakeyaml.Yaml
import java.io.File

/**
 * YAML config parsed with embedded SnakeYAML (no runtime yq dependency).
 *
 * The active config is <city-dir>/city.yaml, located by a resolution chain
 * (SPEC §3.1, first hit wins): GORK_CITY_FILE > GORK_CITY_DIR > CWD discovery
 * (nearest city.yaml at/above $PWD) > <cities-file> default > XDG fallback.
 * The legacy GORK_CONFIG / .city_dir are retired.
 */
object Cfg {
    fun expandTilde(p: String?): String = when {
        p == null -> ""
        p.startsWith("~") -> (System.getenv("HOME") ?: "") + p.substring(1)
        else -> p
    }

    private fun env(k: String): String = System.getenv(k)?.takeIf { it.isNotEmpty() } ?: ""

    /** Host registry of city-dir paths (a list + a default). */
    fun citiesFile(): String =
        env("GORK_CITIES_FILE").ifEmpty {
            (System.getenv("XDG_CONFIG_HOME")?.takeIf { it.isNotEmpty() } ?: (System.getenv("HOME") + "/.config")) +
                "/gork/cities.yaml"
        }

    /** XDG fallback city-dir, used when nothing else pins one. */
    fun xdgCityDir(): String =
        (System.getenv("XDG_DATA_HOME")?.takeIf { it.isNotEmpty() } ?: (System.getenv("HOME") + "/.local/share")) +
            "/gork"

    /** Walk up from $PWD for the nearest dir holding city.yaml (git-.git-style). */
    fun discoverCityDir(): String? {
        var d: File? = File(System.getProperty("user.dir"))
        while (d != null) {
            if (File(d, "city.yaml").isFile) return d.path
            if (d.path == "/") return null
            d = d.parentFile
        }
        return null
    }

    /** Parse a YAML file into a map (empty on any error / non-map). */
    @Suppress("UNCHECKED_CAST")
    fun parseFile(path: String): Map<String, Any?> = try {
        (Yaml().load<Any?>(File(path).readText()) as? Map<String, Any?>) ?: emptyMap()
    } catch (e: Exception) {
        emptyMap()
    }

    /** The registry default city-dir (<cities-file> .default), tilde-expanded. */
    fun registryDefaultDir(): String? {
        val cf = citiesFile()
        if (!File(cf).isFile) return null
        val d = (parseFile(cf)["default"] as? String)?.takeIf { it.isNotEmpty() } ?: return null
        return expandTilde(d)
    }

    /** Resolve the active city-dir (holds city.yaml + worktrees/ + mirrors/). */
    fun cityDir(): String {
        env("GORK_CITY_FILE").takeIf { it.isNotEmpty() }?.let { return File(it).absoluteFile.parent ?: "/" }
        env("GORK_CITY_DIR").takeIf { it.isNotEmpty() }?.let { return it }
        discoverCityDir()?.let { return it }
        registryDefaultDir()?.let { return it }
        return xdgCityDir()
    }

    /** Resolve the active city.yaml path (what get/list/envLines read). */
    fun cityFile(): String {
        env("GORK_CITY_FILE").takeIf { it.isNotEmpty() }?.let { return it }
        return cityDir() + "/city.yaml"
    }

    private val raw: Map<String, Any?> by lazy { parseFile(cityFile()) }

    private fun navigate(keys: Array<out String>): Any? {
        var cur: Any? = raw
        for (k in keys) {
            val m = cur as? Map<*, *> ?: return null
            cur = m[k]
        }
        return cur
    }

    fun scalar(v: Any?): String = when (v) {
        null -> ""
        is Boolean -> if (v) "true" else "false"
        else -> v.toString()
    }

    fun get(vararg keys: String): String = scalar(navigate(keys))

    fun list(vararg keys: String): List<String> =
        (navigate(keys) as? List<*>)?.map { scalar(it) } ?: emptyList()

    /** Navigate to a node and return it raw (map/list/scalar/null). */
    fun node(vararg keys: String): Any? = navigate(keys)

    fun resolve(cli: String, def: String, vararg keys: String): String {
        if (cli.isNotEmpty()) return cli
        val v = get(*keys)
        return if (v.isEmpty()) def else v
    }

    /** Navigate to a map and return KEY=VALUE lines. */
    fun envLines(vararg keys: String): List<String> =
        (navigate(keys) as? Map<*, *>)?.map { (k, v) -> "$k=${scalar(v)}" } ?: emptyList()
}
