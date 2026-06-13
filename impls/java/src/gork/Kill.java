package gork;

public final class Kill {
    public static void run(String[] args) {
        boolean force = false, allStopped = false;
        String cliRepo = "", target = "";
        for (int i = 0; i < args.length; i++) {
            switch (args[i]) {
                case "--force": force = true; break;
                case "--all-stopped": allStopped = true; break;
                case "--repo": cliRepo = (i + 1 < args.length) ? args[++i] : ""; break;
                default:
                    if (args[i].startsWith("-")) throw new Core.ExitException(Core.EX_GENERIC, "unknown kill option: " + args[i]);
                    target = args[i];
            }
        }

        String repo = Cfg.resolve(cliRepo, "", "default_repo");
        String mirror = Git.mirrorPath(repo);
        String cityDir = Prompt.envOr("GORK_CITY_DIR", Cfg.expandTilde(Cfg.get("city_dir")));

        if (allStopped) {
            String out = Tmux.t("list-windows", "-t", Tmux.city(), "-F", "#{window_name}|#{pane_dead}").out();
            for (String line : out.split("\n", -1)) {
                if (line.isBlank()) continue;
                String[] f = line.split("\\|", 2);
                if (f.length < 2 || f[0].equals("_placeholder") || !f[1].equals("1")) continue;
                Git.worktreeRemove(mirror, true, cityDir + "/worktrees/" + f[0]);
                Tmux.killWindow(f[0]);
            }
            return;
        }

        if (target.isEmpty()) throw new Core.ExitException(Core.EX_GENERIC, "usage: gork kill <session> | --all-stopped");
        Tmux.WinResolve wr = Tmux.resolveWindow(target);
        if (wr.code() == Core.EX_NOTFOUND) throw new Core.ExitException(Core.EX_NOTFOUND, "session not found: " + target);
        if (wr.code() != 0) throw new Core.ExitException(Core.EX_GENERIC, "ambiguous target: " + target);

        String win = wr.name();
        String wt = cityDir + "/worktrees/" + win;
        if (!force && Git.isDirty(wt)) {
            throw new Core.ExitException(Core.EX_REFUSED, "refused: " + win + " worktree has uncommitted work; use --force");
        }
        Git.worktreeRemove(mirror, true, wt);
        Tmux.killWindow(win);
    }
}
