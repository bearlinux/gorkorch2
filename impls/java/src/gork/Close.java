package gork;

public final class Close {
    public static void run(String[] args) {
        String target = args.length > 0 ? args[0] : "";

        String win;
        if (!target.isEmpty()) {
            Tmux.WinResolve wr = Tmux.resolveWindow(target);
            if (wr.code() == Core.EX_NOTFOUND) throw new Core.ExitException(Core.EX_NOTFOUND, "session not found: " + target);
            if (wr.code() != 0) throw new Core.ExitException(Core.EX_REFUSED, "ambiguous target: " + target);
            win = wr.name();
        } else {
            String w = Tmux.paneWindowName();
            if (w == null || !w.contains("_")) {
                throw new Core.ExitException(Core.EX_REFUSED, "cannot self-resolve calling window ($TMUX_PANE)");
            }
            win = w;
        }

        String role = Naming.parseSession(win)[0];
        String keep = Cfg.get("roles", role, "keep_worktree");
        String cityDir = Cfg.resolveCityDir();
        String worktree = cityDir + "/worktrees/" + win;
        String mirror = Git.mirrorPath(Cfg.get("default_repo"));

        // git is always invoked with -C <mirror>, never from inside the worktree,
        // so the chdir-before-remove requirement holds structurally (Java can't chdir).
        // Roles default to ephemeral; keep_worktree:true roles keep their worktree.
        if (!keep.equals("true")) Git.worktreeRemove(mirror, true, worktree);
        Tmux.killWindow(win);
    }
}
