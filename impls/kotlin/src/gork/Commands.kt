package gork

import java.io.File

fun envStr(k: String): String = System.getenv(k) ?: ""

/** Roles dir: --roles-dir override, else <city-dir>/roles (SPEC §3.1). */
fun resolveRolesDir(cli: String): String =
    if (cli.isNotEmpty()) cli else Cfg.cityDir() + "/roles"

private fun parseOutput(args: Array<String>): String {
    var output = "table"
    var i = 0
    while (i < args.size) {
        when {
            args[i] == "--output" && i + 1 < args.size -> { output = args[i + 1]; i++ }
            args[i].startsWith("--output=") -> output = args[i].removePrefix("--output=")
        }
        i++
    }
    return output
}

fun cmdWhoami(args: Array<String>) {
    val output = parseOutput(args)
    val role: String; val slug: String; val session: String; val city: String
    val ar = System.getenv("AGENT_ROLE"); val asl = System.getenv("AGENT_SLUG")
    if (!ar.isNullOrEmpty() && !asl.isNullOrEmpty()) {
        role = ar; slug = asl
        session = System.getenv("AGENT_SESSION")?.takeIf { it.isNotEmpty() } ?: Naming.sessionName(role, slug)
        city = System.getenv("AGENT_CITY") ?: ""
    } else {
        val w = Tmux.paneWindowName()
        if (w == null || !w.contains("_")) throw ExitException(EX_NOTFOUND, "not inside a managed agent window")
        val (r, s) = Naming.parseSession(w); role = r; slug = s; session = w; city = Tmux.city()
    }
    if (output == "json")
        println("{\"role\":\"${jsonEscape(role)}\",\"slug\":\"${jsonEscape(slug)}\",\"session\":\"${jsonEscape(session)}\",\"city\":\"${jsonEscape(city)}\"}")
    else
        println("role=$role slug=$slug session=$session city=$city")
}

fun cmdList(args: Array<String>) {
    val output = parseOutput(args)
    val sess = Tmux.city()
    val rows = Tmux.listWindowsRaw().split("\n")
    if (output == "json") {
        val items = rows.filter { it.isNotBlank() }.mapNotNull { line ->
            val f = line.split("|", limit = 3)
            if (f.size < 3 || f[1] == "_placeholder") null
            else "{\"index\":${f[0]},\"name\":\"${jsonEscape(f[1])}\",\"pid\":${f[2]}}"
        }
        println("{\"session\":\"${jsonEscape(sess)}\",\"windows\":[${items.joinToString(",")}]}")
    } else {
        println("session: $sess")
        for (line in rows) {
            if (line.isBlank()) continue
            val f = line.split("|", limit = 3)
            if (f.size < 3 || f[1] == "_placeholder") continue
            println("  %-3s %-24s (pid %s)".format(f[0], f[1], f[2]))
        }
    }
}

fun cmdSpawn(args: Array<String>) {
    if (args.size < 2 || args[0].startsWith("-") || args[1].startsWith("-"))
        throw ExitException(EX_GENERIC, "usage: gork spawn <role> <slug>")
    val role = args[0]; val slugIn = args[1]
    if (role.contains("_")) throw ExitException(EX_GENERIC, "role name must not contain '_': $role")

    var cliRepo = ""; var cliBranch = ""; var cliFirst = ""; var cliRolesDir = ""; var cliRuntime = ""; var cliModel = ""
    var dry = false; var reuse = false; var switchW = false
    val cliEnvs = mutableListOf<String>()
    var i = 2
    fun next(): String { i++; return if (i < args.size) args[i] else "" }
    while (i < args.size) {
        when (args[i]) {
            "--repo" -> cliRepo = next()
            "--branch" -> cliBranch = next()
            "--first-action" -> cliFirst = next()
            "--roles-dir" -> cliRolesDir = next()
            "--runtime" -> cliRuntime = next()
            "--model" -> cliModel = next()
            "--input-wait-timeout" -> next()
            "--env" -> cliEnvs.add(next())
            "--switch" -> switchW = true
            "--dry-run" -> dry = true
            "--reuse-worktree" -> reuse = true
            else -> throw ExitException(EX_GENERIC, "unknown spawn option: ${args[i]}")
        }
        i++
    }

    val slug = Naming.normalizeSlug(role, slugIn)
    val session = Naming.sessionName(role, slug)

    // Resolve deployment values (cli > config > default).
    val repo = Cfg.resolve(cliRepo, "", "default_repo")
    if (repo.isEmpty()) throw ExitException(EX_GENERIC, "no repo: pass --repo or set .default_repo")
    val main = Cfg.expandTilde(Cfg.get("repos", repo, "path"))
    if (main.isEmpty()) throw ExitException(EX_GENERIC, "repo path unknown for: $repo")
    val branch = Cfg.resolve(cliBranch, "master", "repos", repo, "default_branch")
    val forgeUrl = Cfg.get("repos", repo, "forge_url")
    var runtime = Cfg.resolve(cliRuntime, "", "roles", role, "runtime")
    if (runtime.isEmpty()) runtime = Cfg.get("default_runtime")
    if (runtime.isEmpty()) runtime = Cfg.get("fallback_runtime")

    // Model: --model (a bare id, or a <runtime>:<model> tuple that also reselects
    // the runtime) > role override default_model > runtime default_model. (SPEC §2.1)
    var modelExplicit = ""
    if (cliModel.contains(":")) {
        val mrt = cliModel.substringBefore(":")
        if (!Adapter.isKnown(mrt)) throw ExitException(EX_GENERIC, "unknown runtime in --model: $mrt")
        runtime = mrt; modelExplicit = cliModel.substringAfter(":")
    } else if (cliModel.isNotEmpty()) {
        modelExplicit = cliModel
    }
    if (!Adapter.isKnown(runtime)) throw ExitException(EX_GENERIC, "unknown runtime: $runtime")
    val rt = Adapter.forName(runtime)

    val cityDir = Cfg.cityDir()
    val worktree = "$cityDir/worktrees/$session"
    val rolesDir = resolveRolesDir(cliRolesDir)
    val mirror = Git.mirrorPath(repo)

    // Effective runtime = runtime record ⊕ role runtime_overrides; read via SpawnCtx
    // by the adapters, hooks, and extra_args/extra_env below.
    val eff = SpawnCtx.effectiveRuntime(runtime, role)
    var model = modelExplicit
    if (model.isEmpty()) model = Cfg.scalar(eff["default_model"])

    var firstTurn = cliFirst.ifEmpty { Cfg.get("roles", role, "first_turn") }
    if (firstTurn.isEmpty()) firstTurn = "Follow your role prompt."

    val promptPath = rt.promptPath(worktree)

    // Interpolation context for extra_args / extra_env / hook args (SPEC §2.1).
    val ctxMap = mapOf(
        "role" to role, "slug" to slug, "session" to session, "city" to envStr("GORK_CITY"),
        "city_dir" to cityDir, "repo" to repo, "repo_path" to main, "branch" to branch,
        "runtime" to runtime, "model" to model, "worktree" to worktree, "mirror" to mirror,
        "forge_url" to forgeUrl, "first_action" to firstTurn, "roles_dir" to rolesDir,
    )
    val sc = SpawnCtx(ctxMap, eff)
    val ident = mapOf(
        "AGENT_ROLE" to role, "AGENT_SLUG" to slug,
        "AGENT_SESSION" to session, "AGENT_CITY" to envStr("GORK_CITY"),
    )

    // --- collision checks (no session side effects, so --dry-run stays clean) ---
    if (Tmux.windowExists(session)) throw ExitException(EX_GENERIC, "tmux window already exists: $session")
    if (File(worktree).isDirectory && !reuse) throw ExitException(EX_GENERIC, "worktree exists (use --reuse-worktree): $worktree")

    if (dry) {
        println("plan: spawn $role $slug")
        println("  session:    $session")
        println("  repo:       $repo ($main)")
        println("  branch:     $branch")
        println("  worktree:   $worktree")
        println("  runtime:    $runtime")
        println("  model:      ${if (model.isEmpty()) "(default)" else model}")
        println("  first turn: $firstTurn")
        println("  env:        AGENT_ROLE=$role AGENT_SLUG=$slug AGENT_SESSION=$session AGENT_CITY=${envStr("GORK_CITY")}")
        Hook.display(sc, "pre_spawn_hook").takeIf { it.isNotEmpty() }?.let { println("  pre-spawn:  $it") }
        Hook.display(sc, "pre_runtime_hook").takeIf { it.isNotEmpty() }?.let { println("  pre-runtime: $it") }
        Cfg.get("mem_cap").takeIf { it.isNotEmpty() }?.let { println("  mem cap:    $it (systemd-run)") }
        println("  prompt ($promptPath):")
        println("  prompt layers:")
        for (l in Prompt.composePlan(role, rolesDir, worktree)) println(l)
        return
    }

    // --- pre-spawn hook (§2.1): runs before any side effects; abort -> exit 4 ---
    if (Hook.run(sc, "pre_spawn_hook", cityDir, ident) != 0) throw ExitException(4, "pre-spawn hook aborted")

    // --- create worktree (or reuse) ---
    Git.ensureMirror(repo, main)
    Git.ffCheck(mirror, branch)
    if (reuse) {
        if (!File(worktree).isDirectory) throw ExitException(EX_GENERIC, "no worktree to reuse: $worktree")
    } else {
        try { Git.worktreeAddDetached(mirror, worktree, branch) }
        catch (e: ExitException) { File(worktree).deleteRecursively(); throw e }
    }

    // --- pre-runtime hook (§2.1): after worktree add, BEFORE compose (so a
    // hook-generated layer file is included); abort removes the worktree -> exit 4 ---
    if (Hook.run(sc, "pre_runtime_hook", worktree, ident) != 0) {
        Git.worktreeRemove(mirror, true, worktree); throw ExitException(4, "pre-runtime hook aborted")
    }

    // --- compose prompt (runtime decides file format/location) ---
    rt.writePrompt(role, rolesDir, worktree, promptPath)

    // --- build window: identity env + adapter env + config env, then runtime argv ---
    Tmux.ensureSession()
    val env = mutableListOf("AGENT_ROLE=$role", "AGENT_SLUG=$slug", "AGENT_SESSION=$session", "AGENT_CITY=${envStr("GORK_CITY")}")
    env.addAll(rt.env())
    // Env precedence (§2.1, §344): city .env < role .env < runtime extra_env < --env.
    env.addAll(Cfg.envLines("env"))
    env.addAll(Cfg.envLines("roles", role, "env"))
    for ((k, v) in sc.rtEnvLines()) env.add("$k=${sc.interp(v)}")
    env.addAll(cliEnvs)

    var argv = rt.buildArgv(sc, session, promptPath, model)
    // Effective extra_args, ${var}-interpolated, appended to every runtime's argv.
    for (xa in sc.rtList("extra_args")) if (xa.isNotEmpty()) argv = argv + sc.interp(xa)
    val memcap = Cfg.get("mem_cap")                 // §381
    if (memcap.isNotEmpty() && sh(listOf("sh", "-c", "command -v systemd-run")).rc == 0) {
        argv = listOf("systemd-run", "--user", "--scope", "-p", "MemoryMax=$memcap", "--") + argv
    }
    try { Tmux.newWindow(session, worktree, env, argv) }
    catch (e: ExitException) { Git.worktreeRemove(mirror, false, worktree); throw e }
    if (Cfg.get("reap_placeholder") == "true") Tmux.killWindow("_placeholder")   // §370
    rt.postSpawn(session, worktree)
    rt.waitInputReady(sc, session)                                               // §358
    Tmux.pasteInject(session, firstTurn)
    if (switchW) Tmux.t("select-window", "-t", session)
}

fun cmdSend(args: Array<String>) {
    var force = false
    val pos = mutableListOf<String>()
    var i = 0
    while (i < args.size) {
        val a = args[i]
        when {
            a == "--force-mid-turn" -> force = true
            a == "--" -> { for (j in i + 1 until args.size) pos.add(args[j]); i = args.size }
            a.startsWith("-") -> throw ExitException(EX_GENERIC, "unknown send option: $a")
            else -> pos.add(a)
        }
        i++
    }
    if (pos.size < 2 || pos[0].isEmpty() || pos[1].isEmpty()) throw ExitException(EX_GENERIC, "usage: gork send <session> <text>")
    val session = pos[0]; val text = pos[1]
    val wr = Tmux.resolveWindow(session)
    if (wr.code != 0) throw ExitException(EX_NOTFOUND, "session not found or ambiguous: $session")
    val win = wr.name!!
    val role = Naming.parseSession(win).first
    var runtime = Cfg.get("roles", role, "runtime"); if (runtime.isEmpty()) runtime = Cfg.get("default_runtime")
    if (!force && Classify.paneState(win, runtime) == "running") {
        var snip = Tmux.capture(win).replace("\n", " ").trim()
        if (snip.length > 80) snip = snip.substring(snip.length - 80)
        throw ExitException(EX_REFUSED, "refused: $win is mid-turn ($snip); use --force-mid-turn")
    }
    Tmux.pasteInject(win, text)
}

fun cmdClose(args: Array<String>) {
    val target = if (args.isNotEmpty()) args[0] else ""
    val win: String
    if (target.isNotEmpty()) {
        val wr = Tmux.resolveWindow(target)
        if (wr.code == EX_NOTFOUND) throw ExitException(EX_NOTFOUND, "session not found: $target")
        if (wr.code != 0) throw ExitException(EX_REFUSED, "ambiguous target: $target")
        win = wr.name!!
    } else {
        val w = Tmux.paneWindowName()
        if (w == null || !w.contains("_")) throw ExitException(EX_REFUSED, "cannot self-resolve calling window (\$TMUX_PANE)")
        win = w
    }
    val role = Naming.parseSession(win).first
    val keep = Cfg.get("roles", role, "keep_worktree")
    val cityDir = Cfg.cityDir()
    val worktree = "$cityDir/worktrees/$win"
    val mirror = Git.mirrorPath(Cfg.get("default_repo"))
    // Roles default to ephemeral (worktree removed); keep_worktree:true keeps theirs.
    if (keep != "true") Git.worktreeRemove(mirror, true, worktree)
    Tmux.killWindow(win)
}

fun cmdKill(args: Array<String>) {
    var force = false; var allStopped = false; var cliRepo = ""; var target = ""
    var i = 0
    while (i < args.size) {
        when (args[i]) {
            "--force" -> force = true
            "--all-stopped" -> allStopped = true
            "--repo" -> { if (i + 1 < args.size) { i++; cliRepo = args[i] } }
            else -> { if (args[i].startsWith("-")) throw ExitException(EX_GENERIC, "unknown kill option: ${args[i]}"); target = args[i] }
        }
        i++
    }
    val repo = Cfg.resolve(cliRepo, "", "default_repo")
    val mirror = Git.mirrorPath(repo)
    val cityDir = Cfg.cityDir()
    if (allStopped) {
        val out = Tmux.t("list-windows", "-t", Tmux.city(), "-F", "#{window_name}|#{pane_dead}").out
        for (line in out.split("\n")) {
            if (line.isBlank()) continue
            val f = line.split("|", limit = 2)
            if (f.size < 2 || f[0] == "_placeholder" || f[1] != "1") continue
            Git.worktreeRemove(mirror, true, "$cityDir/worktrees/${f[0]}")
            Tmux.killWindow(f[0])
        }
        return
    }
    if (target.isEmpty()) throw ExitException(EX_GENERIC, "usage: gork kill <session> | --all-stopped")
    val wr = Tmux.resolveWindow(target)
    if (wr.code == EX_NOTFOUND) throw ExitException(EX_NOTFOUND, "session not found: $target")
    if (wr.code != 0) throw ExitException(EX_GENERIC, "ambiguous target: $target")
    val win = wr.name!!
    val wt = "$cityDir/worktrees/$win"
    if (!force && Git.isDirty(wt)) throw ExitException(EX_REFUSED, "refused: $win worktree has uncommitted work; use --force")
    Git.worktreeRemove(mirror, true, wt)
    Tmux.killWindow(win)
}

fun cmdWatch(args: Array<String>) {
    var interval = 5.0; var threshold = 3; var reap = false; var win = ""
    var i = 0
    while (i < args.size) {
        when (args[i]) {
            "--interval" -> { if (i + 1 < args.size) { i++; interval = args[i].toDoubleOrNull() ?: 5.0 } }
            "--idle-threshold" -> { if (i + 1 < args.size) { i++; threshold = args[i].toIntOrNull() ?: 3 } }
            "--reap" -> reap = true
            else -> { if (args[i].startsWith("-")) throw ExitException(EX_GENERIC, "unknown watch option: ${args[i]}"); win = args[i] }
        }
        i++
    }
    if (win.isEmpty()) throw ExitException(EX_GENERIC, "usage: gork watch <window>")
    if (!Tmux.windowExists(win)) throw ExitException(EX_NOTFOUND, "window not found at first poll: $win")
    val role = Naming.parseSession(win).first
    var runtime = Cfg.get("roles", role, "runtime"); if (runtime.isEmpty()) runtime = Cfg.get("default_runtime")
    var idle = 0
    while (true) {
        if (!Tmux.windowExists(win)) return
        if (Classify.paneState(win, runtime) == "idle") idle++ else idle = 0
        if (reap && idle >= threshold) { cmdClose(arrayOf(win)); return }
        Thread.sleep((interval * 1000).toLong())
    }
}

fun cmdUsage(args: Array<String>) {
    var timeout = 10
    var i = 0
    while (i < args.size) { if (args[i] == "--timeout" && i + 1 < args.size) { i++; timeout = args[i].toIntOrNull() ?: 10 }; i++ }
    val bin = Cfg.get("runtimes", "claude-code", "bin").ifEmpty { "claude" }
    Tmux.ensureSession()
    val w = "_usage_probe_${ProcessHandle.current().pid()}"
    if (Tmux.t("new-window", "-d", "-t", Tmux.city(), "-n", w, "$bin usage").rc != 0)
        throw ExitException(EX_REFUSED, "couldn't launch claude for /usage probe")
    var cap = ""
    for (n in 0 until timeout * 5) {
        cap = Tmux.capture(w)
        if (cap.contains("5-hour") || cap.contains("5h")) break
        Thread.sleep(200)
    }
    cap = Tmux.capture(w)
    Tmux.killWindow(w)
    if (cap.isBlank()) throw ExitException(EX_REFUSED, "couldn't reach Claude (no /usage output)")
    val five = pct(cap, "5-?h(?:our)?")
    val week = pct(cap, "[Ww]eek(?:ly)?")
    if (five == null || week == null) throw ExitException(EX_GENERIC, "/usage format not recognized")
    println("{\"five_hour_remaining_pct\":$five,\"weekly_remaining_pct\":$week}")
}

private fun pct(s: String, prefix: String): Int? =
    Regex("$prefix[^%]*?(\\d+)%").find(s)?.groupValues?.get(1)?.toIntOrNull()
