package gork;

public final class Classify {
    // "running" (mid-turn) or "idle". Idle patterns win over mid-turn so
    // end-of-turn footers read idle even if a verb appears earlier.
    static String paneState(String session, String runtime) {
        if (runtime == null || runtime.isEmpty()) runtime = Cfg.get("default_runtime");
        String cap = Tmux.capture(session);
        if (cap.isBlank()) return "idle";
        for (String p : Cfg.list("runtimes", runtime, "background_patterns")) {   // §374
            if (!p.isEmpty() && cap.contains(p)) return "running";
        }
        for (String p : Cfg.list("runtimes", runtime, "idle_patterns")) {
            if (!p.isEmpty() && cap.contains(p)) return "idle";
        }
        for (String p : Cfg.list("runtimes", runtime, "midturn_patterns")) {
            if (!p.isEmpty() && cap.contains(p)) return "running";
        }
        return "idle";
    }
}
