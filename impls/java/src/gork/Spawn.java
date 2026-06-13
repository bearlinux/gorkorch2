package gork;

import java.io.File;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

public final class Spawn {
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
                case "--repo": cliRepo = arg(args, ++i); break;
                case "--branch": cliBranch = arg(args, ++i); break;
                case "--first-action": cliFirst = arg(args, ++i); break;
                case "--roles-dir": cliRolesDir = arg(args, ++i); break;
                case "--runtime": cliRuntime = arg(args, ++i); break;
                case "--model": cliModel = arg(args, ++i); break;
                case "--input-wait-timeout": arg(args, ++i); break;
                case "--env": cliEnvs.add(arg(args, ++i)); break;
                case "--switch": switchW = true; break;
                case "--dry-run": dry = true; break;
                case "--reuse-worktree": reuse = true; break;
                default: throw new Core.ExitException(Core.EX_GENERIC, "unknown spawn option: " + args[i]);
            }
        }

        String slug = Naming.normalizeSlug(role, slugIn);
        String session = Naming.sessionName(role, slug);

        String repo = Cfg.resolve(cliRepo, "", "default_repo");
        if (repo.isEmpty()) throw new Core.ExitException(Core.EX_GENERIC, "no repo: pass --repo or set .default_repo");
        String main = Cfg.expandTilde(Cfg.get("repos", repo, "path"));
        if (main.isEmpty()) throw new Core.ExitException(Core.EX_GENERIC, "repo path unknown for: " + repo);
        String branch = Cfg.resolve(cliBranch, "master", "repos", repo, "default_branch");
        String runtime = Cfg.resolve(cliRuntime, "", "roles", role, "runtime");
        if (runtime.isEmpty()) runtime = Cfg.get("default_runtime");
        if (runtime.isEmpty()) runtime = Cfg.get("fallback_runtime");
        Adapter rt = Adapter.forName(runtime);

        String modelIn = cliModel.isEmpty() ? Cfg.get("roles", role, "model") : cliModel;
        String model = "";
        if (!modelIn.isEmpty()) {
            String r = Cfg.get("models", modelIn);
            model = r.isEmpty() ? modelIn : r;
        }
        String firstTurn = cliFirst;
        if (firstTurn.isEmpty()) firstTurn = Cfg.get("roles", role, "first_turn");
        if (firstTurn.isEmpty()) firstTurn = "Follow your role prompt.";
        String rolesDir = resolveRolesDir(cliRolesDir);
        String cityDir = Prompt.envOr("GORK_CITY_DIR", Cfg.expandTilde(Cfg.get("city_dir")));
        String worktree = cityDir + "/worktrees/" + session;
        String promptPath = rt.promptPath(worktree);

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
                    role, slug, session, envStr("GORK_CITY"));
            String dh = Cfg.get("pre_spawn_hook");
            if (!dh.isEmpty()) System.out.printf("  pre-spawn:  %s%n", dh);
            String dmc = Cfg.get("mem_cap");
            if (!dmc.isEmpty()) System.out.printf("  mem cap:    %s (systemd-run)%n", dmc);
            System.out.printf("  prompt (%s):%n", promptPath);
            System.out.printf("  prompt layers:%n");
            for (String l : Prompt.composePlan(role, rolesDir, worktree)) System.out.println(l);
            return;
        }

        // §337 pre-spawn hook: runs before any side effects; abort -> exit 4.
        String hook = Cfg.get("pre_spawn_hook");
        if (!hook.isEmpty()) {
            try {
                ProcessBuilder pb = new ProcessBuilder("bash", "-c", hook).redirectErrorStream(true);
                pb.environment().put("AGENT_ROLE", role);
                pb.environment().put("AGENT_SLUG", slug);
                pb.environment().put("AGENT_SESSION", session);
                pb.environment().put("AGENT_CITY", envStr("GORK_CITY"));
                Process p = pb.start();
                p.getInputStream().readAllBytes();
                if (p.waitFor() != 0) throw new Core.ExitException(4, "pre-spawn hook aborted: " + hook);
            } catch (java.io.IOException | InterruptedException ex) {
                throw new Core.ExitException(4, "pre-spawn hook aborted: " + hook);
            }
        }

        String mirror = Git.ensureMirror(repo, main);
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

        rt.writePrompt(role, rolesDir, worktree, promptPath);

        Tmux.ensureSession();
        List<String> env = new ArrayList<>(List.of(
                "AGENT_ROLE=" + role,
                "AGENT_SLUG=" + slug,
                "AGENT_SESSION=" + session,
                "AGENT_CITY=" + envStr("GORK_CITY")));
        env.addAll(rt.env());
        env.addAll(Cfg.envLines("env"));                  // §344 city env
        env.addAll(Cfg.envLines("roles", role, "env"));   // role env (more specific)
        env.addAll(cliEnvs);                              // cli wins (applied last)

        List<String> argv = rt.buildArgv(session, promptPath, model);
        String memcap = Cfg.get("mem_cap");               // §381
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

        if (Cfg.get("reap_placeholder").equals("true")) Tmux.killWindow("_placeholder");   // §370
        rt.postSpawn(session, worktree);
        rt.waitInputReady(session);                                                        // §358
        Tmux.pasteInject(session, firstTurn);
        if (switchW) Tmux.t("select-window", "-t", session);
    }

    static String arg(String[] a, int i) { return i < a.length ? a[i] : ""; }

    static String envStr(String k) {
        String v = System.getenv(k);
        return v == null ? "" : v;
    }

    static String resolveRolesDir(String cli) {
        if (!cli.isEmpty()) return cli;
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
