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

    public record WinResolve(String name, int code) {}

    static void ensureSession() {
        if (t("has-session", "-t", city()).rc() != 0) {
            t("new-session", "-d", "-s", city(), "-n", "_placeholder");
        }
    }

    static boolean windowExists(String name) {
        for (String l : t("list-windows", "-t", city(), "-F", "#{window_name}").out().split("\n", -1)) {
            if (l.equals(name)) return true;
        }
        return false;
    }

    // code 0 ok, EX_NOTFOUND none, EX_REFUSED ambiguous.
    static WinResolve resolveWindow(String q) {
        List<String> m = new ArrayList<>();
        for (String l : t("list-windows", "-t", city(), "-F", "#{window_name}").out().split("\n", -1)) {
            if (l.equals(q)) m.add(l);
        }
        if (m.isEmpty()) return new WinResolve(null, Core.EX_NOTFOUND);
        if (m.size() > 1) return new WinResolve(null, Core.EX_REFUSED);
        return new WinResolve(m.get(0), 0);
    }

    static String capture(String target) { return t("capture-pane", "-t", target, "-p").out(); }

    static void pasteInject(String target, String text) {
        t("send-keys", "-t", target, "-l", "--", text);
        try { Thread.sleep(50); } catch (InterruptedException ignore) {}
        t("send-keys", "-t", target, "Enter");
    }

    static void killWindow(String name) { t("kill-window", "-t", name); }

    static String shQuote(String s) {
        if (s.isEmpty()) return "''";
        return "'" + s.replace("'", "'\\''") + "'";
    }

    static String shJoin(List<String> argv) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < argv.size(); i++) {
            if (i > 0) sb.append(" ");
            sb.append(shQuote(argv.get(i)));
        }
        return sb.toString();
    }

    static void newWindow(String name, String cwd, List<String> env, List<String> argv) {
        List<String> args = new ArrayList<>(List.of("new-window", "-d", "-t", city(), "-n", name, "-c", cwd));
        for (String e : env) { args.add("-e"); args.add(e); }
        args.add(shJoin(argv));
        List<String> full = base(args.toArray(new String[0]));
        int total = 0;
        for (String a : full) total += a.length() + 1;
        if (total > 8192) {
            throw new Core.ExitException(Core.EX_GENERIC, "tmux new-window command too long (" + total + " bytes); reduce env/args");
        }
        Core.sh(full);
    }
}
