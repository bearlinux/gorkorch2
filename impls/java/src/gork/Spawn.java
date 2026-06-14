package gork;

import java.io.File;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Create a worktree + tmux window + runtime session (SPEC §2.1). */
public final class Spawn {
    private Spawn() {}

    public static void run(String[] args) {
        if (args.length < 2 || args[0].startsWith("-") || args[1].startsWith("-")) {
            throw new Core.ExitException(Core.EX_GENERIC, "usage: gork spawn <role> <slug>");
        }
        String role = args[0], slugIn = args[1];
        if (role.contains("_")) {
            throw new Core.ExitException(Core.EX_GENERIC, "role name must not contain '_': " + role);
        }

        String cliRepo = "", cliBranch = "", cliFirst = "", cliRolesDir = "", cliRuntime = "", cliModel = "";
        boolean dry = false, reuse = false, switchW = false;
        List<String> cliEnvs = new ArrayList<>();
        for (int i = 2; i < args.length; i++) {
            switch (args[i]) {
                case "--repo" -> cliRepo = arg(args, ++i);
                case "--branch" -> cliBranch = arg(args, ++i);
                case "--first-action" -> cliFirst = arg(args, ++i);
                case "--roles-dir" -> cliRolesDir = arg(args, ++i);
                case "--runtime" -> cliRuntime = arg(args, ++i);
                case "--model" -> cliModel = arg(args, ++i);
                case "--input-wait-timeout" -> arg(args, ++i);
                case "--env" -> cliEnvs.add(arg(args, ++i));
                case "--switch" -> switchW = true;
                case "--dry-run" -> dry = true;
                case "--reuse-worktree" -> reuse = true;
                default -> throw new Core.ExitException(Core.EX_GENERIC, "unknown spawn option: " + args[i]);
            }
        }

        String slug = Naming.normalizeSlug(role, slugIn);
        String session = Naming.sessionName(role, slug);

        // Resolve deployment values (cli > config > default).
        String repo = Cfg.resolve(cliRepo, "", "default_repo");
        if (repo.isEmpty()) throw new Core.ExitException(Core.EX_GENERIC, "no repo: pass --repo or set .default_repo");
        String main = Cfg.expandTilde(Cfg.get("repos", repo, "path"));
        if (main.isEmpty()) throw new Core.ExitException(Core.EX_GENERIC, "repo path unknown for: " + repo);
        String branch = Cfg.resolve(cliBranch, "master", "repos", repo, "default_branch");
        String forgeUrl = Cfg.get("repos", repo, "forge_url");
        String runtime = Cfg.resolve(cliRuntime, Cfg.get("default_runtime"), "roles", role, "runtime");
        if (runtime.isEmpty()) runtime = Cfg.get("fallback_runtime");

        // Model: --model (bare id, or <runtime>:<model> tuple that reselects the
        // runtime) > role runtime_overrides.default_model > runtime default_model.
        String modelExplicit = "";
        if (cliModel.contains(":")) {
            String mrt = cliModel.substring(0, cliModel.indexOf(':'));
            if (!Adapter.known(mrt)) throw new Core.ExitException(Core.EX_GENERIC, "unknown runtime in --model: " + mrt);
            runtime = mrt;
            modelExplicit = cliModel.substring(cliModel.indexOf(':') + 1);
        } else if (!cliModel.isEmpty()) {
            modelExplicit = cliModel;
        }
        if (!Adapter.known(runtime)) throw new Core.ExitException(Core.EX_GENERIC, "unknown runtime: " + runtime);
        Adapter rt = Adapter.forName(runtime);

        String cityDir = Cfg.resolveCityDir();
        String worktree = cityDir + "/worktrees/" + session;
        String rolesDir = cliRolesDir.isEmpty() ? cityDir + "/roles" : cliRolesDir;
        String mirror = Git.mirrorPath(repo);
        String city = Cfg.envOr("GORK_CITY", "");

        // Effective runtime = runtime record ⊕ role runtime_overrides.
        Map<String, Object> eff = SpawnCtx.computeEffective(runtime, role);
        SpawnCtx ctx = new SpawnCtx(eff, role, slug, session, city);

        String model = modelExplicit;
        if (model.isEmpty()) model = ctx.rtGet("default_model");

        String firstTurn = cliFirst;
        if (firstTurn.isEmpty()) firstTurn = Cfg.get("roles", role, "first_turn");
        if (firstTurn.isEmpty()) firstTurn = "Follow your role prompt.";

        String promptPath = rt.promptPath(worktree);

        // Interpolation context for extra_args / extra_env / hook args (SPEC §2.1).
        ctx.vars.put("role", role);
        ctx.vars.put("slug", slug);
        ctx.vars.put("session", session);
        ctx.vars.put("city", city);
        ctx.vars.put("city_dir", cityDir);
        ctx.vars.put("repo", repo);
        ctx.vars.put("repo_path", main);
        ctx.vars.put("branch", branch);
        ctx.vars.put("runtime", runtime);
        ctx.vars.put("model", model);
        ctx.vars.put("worktree", worktree);
        ctx.vars.put("mirror", mirror);
        ctx.vars.put("forge_url", forgeUrl);
        ctx.vars.put("first_action", firstTurn);
        ctx.vars.put("roles_dir", rolesDir);

        // --- collision checks (no session side effects, so --dry-run stays clean) ---
        if (Tmux.windowExists(session)) {
            throw new Core.ExitException(Core.EX_GENERIC, "tmux window already exists: " + session);
        }
        if (new File(worktree).isDirectory() && !reuse) {
            throw new Core.ExitException(Core.EX_GENERIC, "worktree exists (use --reuse-worktree): " + worktree);
        }

        if (dry) {
            System.out.printf("plan: spawn %s %s%n", role, slug);
            System.out.printf("  session:    %s%n", session);
            System.out.printf("  repo:       %s (%s)%n", repo, main);
            System.out.printf("  branch:     %s%n", branch);
            System.out.printf("  worktree:   %s%n", worktree);
            System.out.printf("  runtime:    %s%n", runtime);
            System.out.printf("  model:      %s%n", model.isEmpty() ? "(default)" : model);
            System.out.printf("  first turn: %s%n", firstTurn);
            System.out.printf("  env:        AGENT_ROLE=%s AGENT_SLUG=%s AGENT_SESSION=%s AGENT_CITY=%s%n",
                    role, slug, session, city);
            String hs = ctx.hookDisplay("pre_spawn_hook");
            if (!hs.isEmpty()) System.out.printf("  pre-spawn:  %s%n", hs);
            String hr = ctx.hookDisplay("pre_runtime_hook");
            if (!hr.isEmpty()) System.out.printf("  pre-runtime: %s%n", hr);
            String mc = Cfg.get("mem_cap");
            if (!mc.isEmpty()) System.out.printf("  mem cap:    %s (systemd-run)%n", mc);
            System.out.printf("  prompt (%s):%n", promptPath);
            System.out.printf("  prompt layers:%n");
            for (String l : Prompt.composePlan(role, rolesDir, worktree)) System.out.println(l);
            return;
        }

        // --- pre-spawn hook: runs before any side effects; abort -> exit 4 ---
        if (ctx.runHook("pre_spawn_hook", cityDir) != 0) throw new Core.ExitException(4, "pre-spawn hook aborted");

        // --- create worktree (or reuse) ---
        Git.ensureMirror(repo, main);
        Git.ffCheck(mirror, branch);
        if (reuse) {
            if (!new File(worktree).isDirectory()) {
                throw new Core.ExitException(Core.EX_GENERIC, "no worktree to reuse: " + worktree);
            }
        } else {
            try {
                Git.worktreeAddDetached(mirror, worktree, branch);
            } catch (Core.ExitException e) {
                deleteRec(new File(worktree));
                throw e;
            }
        }

        // --- pre-runtime hook: after worktree add, BEFORE compose (so a
        //     hook-generated layer file is included); abort removes the worktree -> exit 4 ---
        if (ctx.runHook("pre_runtime_hook", worktree) != 0) {
            Git.worktreeRemove(mirror, true, worktree);
            throw new Core.ExitException(4, "pre-runtime hook aborted");
        }

        // --- compose prompt (runtime decides file format/location) ---
        rt.writePrompt(role, rolesDir, worktree, promptPath);

        // --- build window: identity env + adapter env + config env, then runtime argv ---
        Tmux.ensureSession();
        List<String> env = new ArrayList<>(List.of(
                "AGENT_ROLE=" + role,
                "AGENT_SLUG=" + slug,
                "AGENT_SESSION=" + session,
                "AGENT_CITY=" + city));
        env.addAll(rt.env());
        // Env precedence: city .env < role .env < runtime extra_env < --env.
        env.addAll(Cfg.envLines("env"));
        env.addAll(Cfg.envLines("roles", role, "env"));
        for (String[] kv : ctx.rtEnvPairs()) env.add(kv[0] + "=" + ctx.interp(kv[1]));
        env.addAll(cliEnvs);

        List<String> argv = new ArrayList<>(rt.buildArgv(ctx, session, promptPath, model));
        // Effective extra_args, ${var}-interpolated, appended to every runtime's argv.
        for (String xa : ctx.rtList("extra_args")) if (!xa.isEmpty()) argv.add(ctx.interp(xa));

        // Optional cgroup memory cap: wrap the launch in systemd-run if available.
        String memcap = Cfg.get("mem_cap");
        if (!memcap.isEmpty() && Core.sh(List.of("sh", "-c", "command -v systemd-run")).rc() == 0) {
            List<String> wrapped = new ArrayList<>(List.of("systemd-run", "--user", "--scope", "-p", "MemoryMax=" + memcap, "--"));
            wrapped.addAll(argv);
            argv = wrapped;
        }

        try {
            Tmux.newWindow(session, worktree, env, argv);
        } catch (Core.ExitException e) {
            Git.worktreeRemove(mirror, false, worktree);
            throw e;
        }

        if (Cfg.get("reap_placeholder").equals("true")) Tmux.killWindow("_placeholder");
        rt.postSpawn(session, worktree);
        rt.waitInputReady(ctx, session);
        Tmux.pasteInject(session, firstTurn);
        if (switchW) Tmux.t("select-window", "-t", session);
    }

    static String arg(String[] a, int i) { return i < a.length ? a[i] : ""; }

    /** Resolve the roles-dir override default: --roles-dir > GORK_ROLES_DIR >
     *  config/roles beside the (real) binary > "config/roles". Used by Config too. */
    static String resolveRolesDir(String cli) {
        if (cli != null && !cli.isEmpty()) return cli;
        String e = System.getenv("GORK_ROLES_DIR");
        if (e != null && !e.isEmpty()) return e;
        String exe = ProcessHandle.current().info().command().orElse("");
        if (!exe.isEmpty()) {
            try {
                return Path.of(exe).toRealPath().getParent().resolve("config/roles").toString();
            } catch (Exception ignore) { /* fall through */ }
        }
        return "config/roles";
    }

    static void deleteRec(File f) {
        if (f.isDirectory()) {
            File[] kids = f.listFiles();
            if (kids != null) for (File k : kids) deleteRec(k);
        }
        f.delete();
    }
}
