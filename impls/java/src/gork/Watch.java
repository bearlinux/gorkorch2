package gork;

public final class Watch {
    public static void run(String[] args) {
        double interval = 5;
        int threshold = 3;
        boolean reap = false;
        String win = "";
        for (int i = 0; i < args.length; i++) {
            switch (args[i]) {
                case "--interval": interval = Double.parseDouble(arg(args, ++i)); break;
                case "--idle-threshold": threshold = Integer.parseInt(arg(args, ++i)); break;
                case "--reap": reap = true; break;
                default:
                    if (args[i].startsWith("-")) throw new Core.ExitException(Core.EX_GENERIC, "unknown watch option: " + args[i]);
                    win = args[i];
            }
        }
        if (win.isEmpty()) throw new Core.ExitException(Core.EX_GENERIC, "usage: gork watch <window>");
        if (!Tmux.windowExists(win)) throw new Core.ExitException(Core.EX_NOTFOUND, "window not found at first poll: " + win);

        String role = Naming.parseSession(win)[0];
        String runtime = Cfg.get("roles", role, "runtime");
        if (runtime.isEmpty()) runtime = Cfg.get("default_runtime");

        int idle = 0;
        while (true) {
            if (!Tmux.windowExists(win)) return;                       // disappeared (or reaped)
            if (Classify.paneState(win, runtime).equals("idle")) idle++; else idle = 0;
            if (reap && idle >= threshold) { Close.run(new String[]{win}); return; }
            try { Thread.sleep((long) (interval * 1000)); } catch (InterruptedException ignore) {}
        }
    }

    static String arg(String[] a, int i) { return i < a.length ? a[i] : ""; }
}
