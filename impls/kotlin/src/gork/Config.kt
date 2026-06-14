package gork

import org.yaml.snakeyaml.DumperOptions
import org.yaml.snakeyaml.Yaml
import java.io.File

/**
 * `config {city,repo,runtime}` (SPEC §2.9). The sub-noun is the config layer, the
 * positional <name> is the instance. Every write is create-or-merge (never-delete,
 * idempotent), validated against the embedded schema, .bak'd, and skippable with
 * --dry-run. Replaces the old `setup`.
 */
object Config {
    private fun yaml(): Yaml {
        val o = DumperOptions()
        o.defaultFlowStyle = DumperOptions.FlowStyle.BLOCK
        o.isPrettyFlow = false
        o.splitLines = false
        return Yaml(o)
    }

    /** Absolutize a path (tilde-expand, then anchor a relative path at $PWD). */
    private fun abspath(p: String): String {
        val e = Cfg.expandTilde(p)
        return if (e.startsWith("/")) e else System.getProperty("user.dir") + "/" + e
    }

    /** Read the existing target into a mutable tree, or {} if absent. */
    @Suppress("UNCHECKED_CAST")
    private fun seedTree(target: String): MutableMap<String, Any?> {
        if (File(target).isFile) return deepMutable(Cfg.parseFile(target)) as MutableMap<String, Any?>
        return LinkedHashMap()
    }

    @Suppress("UNCHECKED_CAST")
    private fun deepMutable(v: Any?): Any? = when (v) {
        is Map<*, *> -> {
            val m = LinkedHashMap<String, Any?>()
            for ((k, vv) in v) m[Cfg.scalar(k)] = deepMutable(vv)
            m
        }
        is List<*> -> v.map { deepMutable(it) }.toMutableList()
        else -> v
    }

    @Suppress("UNCHECKED_CAST")
    private fun childMap(parent: MutableMap<String, Any?>, key: String): MutableMap<String, Any?> {
        val existing = parent[key]
        if (existing is MutableMap<*, *>) return existing as MutableMap<String, Any?>
        val m = LinkedHashMap<String, Any?>()
        parent[key] = m
        return m
    }

    /**
     * Create-or-merge: seed from the existing target (or {}), apply [mutate],
     * validate, then .bak + write. dry=true prints instead. Invalid -> exit 2.
     */
    private fun commit(target: String, schema: String, dry: Boolean, mutate: (MutableMap<String, Any?>) -> Unit) {
        val tree = seedTree(target)
        mutate(tree)
        Schema.validate(tree, schema)?.let { msg ->
            System.err.println(msg)
            throw ExitException(EX_GENERIC, "config: merged config is schema-invalid (not written)")
        }
        val dumped = yaml().dump(tree)
        if (dry) {
            print("# merged $target (--dry-run, not written):\n")
            print(dumped)
            return
        }
        File(target).parentFile?.mkdirs()
        if (File(target).isFile) File(target).copyTo(File("$target.bak"), overwrite = true)
        File(target).writeText(dumped)
    }

    // ---- city registry helpers ----

    /** Count registered cities (0 if no registry). */
    private fun registeredCount(): Int {
        val cf = Cfg.citiesFile()
        if (!File(cf).isFile) return 0
        return (Cfg.parseFile(cf)["cities"] as? List<*>)?.size ?: 0
    }

    /** Append a city-dir to <cities-file> .cities (idempotent), set .default if unset. */
    private fun registryAdd(dir: String, dry: Boolean) {
        commit(Cfg.citiesFile(), "cities.schema.json", dry) { tree ->
            @Suppress("UNCHECKED_CAST")
            val cities = (tree["cities"] as? MutableList<Any?>) ?: mutableListOf<Any?>().also { tree["cities"] = it }
            if (!cities.contains(dir)) cities.add(dir)
            if (Cfg.scalar(tree["default"]).isEmpty()) tree["default"] = dir
        }
    }

    /** Map a city name to its registered city-dir by matching .city in each city.yaml. */
    private fun cityDirByName(name: String): String {
        val cf = Cfg.citiesFile()
        if (!File(cf).isFile) throw ExitException(EX_REFUSED, "no city registry; cannot resolve --city $name")
        var match: String? = null
        for (d in (Cfg.parseFile(cf)["cities"] as? List<*>) ?: emptyList<Any?>()) {
            val ds = Cfg.scalar(d); if (ds.isEmpty()) continue
            val dd = Cfg.expandTilde(ds)
            if (Cfg.scalar(Cfg.parseFile("$dd/city.yaml")["city"]) == name) match = dd
        }
        return match ?: throw ExitException(EX_REFUSED, "no registered city named: $name")
    }

    private data class Target(val dir: String, val file: String)

    /**
     * Resolve the target city for `config repo`/`config runtime`. Refuses (exit 3)
     * when 2+ cities are registered and none is pinned by --city/--city-dir, env, or
     * CWD discovery — a non-default write is explicit.
     */
    private fun resolveTarget(cname: String, cdir: String): Target {
        if (cdir.isNotEmpty()) { val d = abspath(cdir); return Target(d, "$d/city.yaml") }
        if (cname.isNotEmpty()) { val d = cityDirByName(cname); return Target(d, "$d/city.yaml") }
        System.getenv("GORK_CITY_FILE")?.takeIf { it.isNotEmpty() }?.let { return Target(File(it).absoluteFile.parent ?: "/", it) }
        System.getenv("GORK_CITY_DIR")?.takeIf { it.isNotEmpty() }?.let { return Target(it, "$it/city.yaml") }
        Cfg.discoverCityDir()?.let { return Target(it, "$it/city.yaml") }
        val n = registeredCount()
        if (n >= 2) throw ExitException(EX_REFUSED, "ambiguous target city ($n registered, none pinned); pass --city/--city-dir or set GORK_CITY_DIR/GORK_CITY_FILE")
        if (n == 1) {
            val d = Cfg.expandTilde(Cfg.scalar((Cfg.parseFile(Cfg.citiesFile())["cities"] as? List<*>)?.firstOrNull()))
            return Target(d, "$d/city.yaml")
        }
        val d = Cfg.xdgCityDir(); return Target(d, "$d/city.yaml")
    }

    // ---- example deployment ----

    /** Deploy the bundled example configs + role set into a city-dir (idempotent). */
    private fun deployExamples(cityDir: String) {
        // config/ beside the binary wins; else the copy embedded in the binary.
        val cfgDir = besideConfigDir()
        if (cfgDir != null) {
            copyIfAbsent("$cfgDir/city.example.yaml", "$cityDir/city.example.yaml")
            copyIfAbsent("$cfgDir/cities.example.yaml", "$cityDir/cities.example.yaml")
            copyTreeIfAbsent(File("$cfgDir/roles"), File("$cityDir/roles"))
        } else if (!deployEmbedded(cityDir)) {
            System.err.println("gork: no example config to deploy (no config/ beside the gork script)")
        }
    }

    /** Directory holding the example config beside the binary, or null. */
    private fun besideConfigDir(): String? {
        runCatching {
            val exe = ProcessHandle.current().info().command().orElse("")
            if (exe.isNotEmpty()) {
                val d = File(File(exe).toPath().toRealPath().parent.toFile(), "config")
                if (File(d, "city.example.yaml").isFile) return d.path
            }
        }
        return null
    }

    /** Deploy the example tree embedded in the binary (resources under /config/). */
    private fun deployEmbedded(cityDir: String): Boolean {
        val mf = Config::class.java.getResourceAsStream("/config/.manifest") ?: return false
        return try {
            mf.bufferedReader().useLines { lines ->
                for (line in lines) {
                    val rel = line.trim()
                    if (rel.isEmpty()) continue
                    // schema/ is internal; deploy city.example.yaml, cities.example.yaml, roles/.
                    if (rel.startsWith("schema/")) continue
                    val dst = File(cityDir, rel)
                    if (dst.exists()) continue
                    val ins = Config::class.java.getResourceAsStream("/config/$rel") ?: continue
                    dst.parentFile?.mkdirs()
                    ins.use { java.nio.file.Files.copy(it, dst.toPath()) }
                }
            }
            true
        } catch (e: Exception) {
            false
        }
    }

    private fun copyIfAbsent(src: String, dst: String) {
        if (File(dst).exists() || !File(src).exists()) return
        File(dst).parentFile?.mkdirs()
        File(src).copyTo(File(dst), overwrite = false)
    }

    private fun copyTreeIfAbsent(src: File, dst: File) {
        if (!src.isDirectory) return
        for (k in src.listFiles() ?: emptyArray()) {
            val d = File(dst, k.name)
            if (k.isDirectory) { d.mkdirs(); copyTreeIfAbsent(k, d) }
            else if (!d.exists()) { d.parentFile?.mkdirs(); k.copyTo(d) }
        }
    }

    // ---- subcommands ----

    private fun cmdCity(args: Array<String>) {
        var name = ""; var cliCityDir = ""; var defaultRuntime = ""
        var noExamples = false; var noRegister = false; var force = false; var dry = false
        var i = 0
        fun next(): String { i++; return if (i < args.size) args[i] else "" }
        while (i < args.size) {
            when (val a = args[i]) {
                "--city-dir" -> cliCityDir = next()
                "--default-runtime" -> defaultRuntime = next()
                "--no-examples" -> noExamples = true
                "--no-register" -> noRegister = true
                "--force" -> force = true
                "--dry-run" -> dry = true
                else -> if (a.startsWith("-")) throw ExitException(EX_GENERIC, "unknown config city option: $a")
                        else if (name.isEmpty()) name = a else throw ExitException(EX_GENERIC, "unexpected argument: $a")
            }
            i++
        }
        if (name.isEmpty()) throw ExitException(EX_GENERIC, "usage: gork config city <name> [--city-dir DIR] [--default-runtime NAME] [--no-examples] [--no-register] [--force] [--dry-run]")

        val cityDir = abspath(cliCityDir.ifEmpty { Cfg.xdgCityDir() + "/" + name })
        val file = "$cityDir/city.yaml"

        // Clobber guard: renaming an already-set, differing .city needs --force.
        if (File(file).isFile) {
            val cur = Cfg.scalar(Cfg.parseFile(file)["city"])
            if (cur.isNotEmpty() && cur != name && !force)
                throw ExitException(EX_REFUSED, "$file already names city '$cur'; use --force to rename to '$name'")
        }

        val mutate: (MutableMap<String, Any?>) -> Unit = { tree ->
            tree["city"] = name
            if (defaultRuntime.isNotEmpty()) tree["default_runtime"] = defaultRuntime
        }

        if (dry) { commit(file, "city.schema.json", true, mutate); return }

        File("$cityDir/mirrors").mkdirs()
        File("$cityDir/worktrees").mkdirs()
        File("$cityDir/roles").mkdirs()
        if (!noExamples) deployExamples(cityDir)
        commit(file, "city.schema.json", false, mutate)
        if (!noRegister) registryAdd(cityDir, false)
        System.err.println("gork: city '$name' configured at $cityDir${if (noRegister) " (unregistered)" else ""}")
    }

    private fun cmdRepo(args: Array<String>) {
        var name = ""; var path = ""; var branch = ""; var forge = ""
        var setDefault = false; var noMirror = false; var dry = false; var cliCity = ""; var cliCityDir = ""
        var i = 0
        fun next(): String { i++; return if (i < args.size) args[i] else "" }
        while (i < args.size) {
            when (val a = args[i]) {
                "--path" -> path = next()
                "--branch" -> branch = next()
                "--forge-url" -> forge = next()
                "--default" -> setDefault = true
                "--no-mirror" -> noMirror = true
                "--city" -> cliCity = next()
                "--city-dir" -> cliCityDir = next()
                "--dry-run" -> dry = true
                else -> if (a.startsWith("-")) throw ExitException(EX_GENERIC, "unknown config repo option: $a")
                        else if (name.isEmpty()) name = a else throw ExitException(EX_GENERIC, "unexpected argument: $a")
            }
            i++
        }
        if (name.isEmpty()) throw ExitException(EX_GENERIC, "usage: gork config repo <name> --path PATH [--branch NAME] [--forge-url URL] [--default] [--no-mirror] [--city NAME | --city-dir DIR] [--dry-run]")

        val t = resolveTarget(cliCity, cliCityDir)
        val file = t.file

        val existingRepos = (Cfg.parseFile(file)["repos"] as? Map<*, *>)
        val isNew = !(File(file).isFile && existingRepos != null && existingRepos.containsKey(name))
        if (isNew && path.isEmpty()) throw ExitException(EX_REFUSED, "new repo '$name' requires --path")

        // Branch: explicit --branch, else (new repo) the checkout's HEAD, else master.
        var br = branch
        if (br.isEmpty() && isNew) {
            br = shOut("git", "-C", Cfg.expandTilde(path), "symbolic-ref", "--short", "HEAD").trim()
            if (br.isEmpty()) br = "master"
        }

        commit(file, "city.schema.json", dry) { tree ->
            val repos = childMap(tree, "repos")
            val r = childMap(repos, name)
            if (path.isNotEmpty()) r["path"] = Cfg.expandTilde(path)
            if (br.isNotEmpty()) r["default_branch"] = br
            if (forge.isNotEmpty()) r["forge_url"] = forge
            if (setDefault) tree["default_repo"] = name
            else if (Cfg.scalar(tree["default_repo"]).isEmpty()) tree["default_repo"] = name
        }
        if (dry) return

        // Best-effort mirror under the target city-dir (SHOULD; skip with --no-mirror).
        if (!noMirror && path.isNotEmpty()) {
            val pp = Cfg.expandTilde(path)
            if (File(pp).isDirectory) {
                try {
                    val m = "${t.dir}/mirrors/$name"
                    if (!File(m).exists()) {
                        File(m).parentFile?.mkdirs()
                        sh(listOf("git", "clone", "-q", "--reference", pp, pp, m))
                    }
                } catch (e: Exception) {
                    System.err.println("gork: mirror setup failed for $name (continuing)")
                }
            }
        }
        System.err.println("gork: repo '$name' configured in $file")
    }

    private fun cmdRuntime(args: Array<String>) {
        var name = ""; var bin = ""; var model = ""; var dry = false; var cliCity = ""; var cliCityDir = ""
        val xargs = mutableListOf<String>(); val xenvs = mutableListOf<String>()
        var i = 0
        fun next(): String { i++; return if (i < args.size) args[i] else "" }
        while (i < args.size) {
            when (val a = args[i]) {
                "--bin" -> bin = next()
                "--default-model" -> model = next()
                "--extra-arg" -> xargs.add(next())
                "--extra-env" -> xenvs.add(next())
                "--city" -> cliCity = next()
                "--city-dir" -> cliCityDir = next()
                "--dry-run" -> dry = true
                else -> if (a.startsWith("-")) throw ExitException(EX_GENERIC, "unknown config runtime option: $a")
                        else if (name.isEmpty()) name = a else throw ExitException(EX_GENERIC, "unexpected argument: $a")
            }
            i++
        }
        if (name.isEmpty()) throw ExitException(EX_GENERIC, "usage: gork config runtime <name> [--bin PATH] [--default-model ID] [--extra-arg ARG] [--extra-env K=V] [--city NAME | --city-dir DIR] [--dry-run]")

        val t = resolveTarget(cliCity, cliCityDir)
        val file = t.file

        commit(file, "city.schema.json", dry) { tree ->
            val runtimes = childMap(tree, "runtimes")
            val r = childMap(runtimes, name)
            // --bin defaults to the runtime name (read-time), so write bin only when given.
            if (bin.isNotEmpty()) r["bin"] = bin
            if (model.isNotEmpty()) r["default_model"] = model
            if (xargs.isNotEmpty()) {
                @Suppress("UNCHECKED_CAST")
                val ea = (r["extra_args"] as? MutableList<Any?>) ?: mutableListOf<Any?>().also { r["extra_args"] = it }
                ea.addAll(xargs)
            }
            if (xenvs.isNotEmpty()) {
                val ee = childMap(r, "extra_env")
                for (kv in xenvs) ee[kv.substringBefore("=")] = kv.substringAfter("=")
            }
        }
        if (!dry) System.err.println("gork: runtime '$name' configured in $file")
    }

    fun run(args: Array<String>) {
        if (args.isEmpty()) throw ExitException(EX_GENERIC, "usage: gork config {city,repo,runtime} <name> [...]")
        val noun = args[0]
        val rest = args.drop(1).toTypedArray()
        when (noun) {
            "city" -> cmdCity(rest)
            "repo" -> cmdRepo(rest)
            "runtime" -> cmdRuntime(rest)
            else -> throw ExitException(EX_GENERIC, "unknown config target: $noun (expected city|repo|runtime)")
        }
    }
}
