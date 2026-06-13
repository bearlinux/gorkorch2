package gork;

import java.util.ArrayList;
import java.util.List;

public final class Tmux {
    static String socket() {
        String s = System.getenv("GORK_TMUX_SOCKET");
        return (s == null || s.isEmpty()) ? "default" : s;
    }

    static List<String> base(String... args) {
        List<String> a = new ArrayList<>(List.of("tmux", "-L", socket()));
        for (String x : args) a.add(x);
        return a;
    }

    static Core.Proc t(String... args) { return Core.sh(base(args)); }

    static String city() {
        String c = System.getenv("GORK_CITY");
        return (c != null && !c.isEmpty()) ? c : Cfg.get("city");
    }

    static String listWindowsRaw() {
        return t("list-windows", "-t", city(), "-F", "#{window_index}|#{window_name}|#{pane_pid}").out();
    }

    // Plain tmux (in-pane $TMUX points at the right server regardless of socket).
    static String paneWindowName() {
        String pane = System.getenv("TMUX_PANE");
        if (pane == null || pane.isEmpty()) return null;
        Core.Proc p = Core.sh(List.of("tmux", "display-message", "-p", "-t", pane, "#{window_name}"));
        if (p.rc() != 0) return null;
        String w = p.out().strip();
        return w.isEmpty() ? null : w;
    }
}
