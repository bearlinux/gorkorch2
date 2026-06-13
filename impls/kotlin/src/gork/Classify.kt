package gork

object Classify {
    // "running" (mid-turn) or "idle". Idle patterns win over mid-turn.
    fun paneState(session: String, runtimeIn: String): String {
        val runtime = runtimeIn.ifEmpty { Cfg.get("default_runtime") }
        val cap = Tmux.capture(session)
        if (cap.isBlank()) return "idle"
        for (p in Cfg.list("runtimes", runtime, "background_patterns")) if (p.isNotEmpty() && cap.contains(p)) return "running"  // §374
        for (p in Cfg.list("runtimes", runtime, "idle_patterns")) if (p.isNotEmpty() && cap.contains(p)) return "idle"
        for (p in Cfg.list("runtimes", runtime, "midturn_patterns")) if (p.isNotEmpty() && cap.contains(p)) return "running"
        return "idle"
    }
}
