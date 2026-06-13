package gork;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class Usage {
    public static void run(String[] args) {
        int timeout = 10;
        for (int i = 0; i < args.length; i++) {
            if (args[i].equals("--timeout") && i + 1 < args.length) timeout = Integer.parseInt(args[++i]);
        }
        String bin = Cfg.get("runtimes", "claude-code", "bin");
        if (bin.isEmpty()) bin = "claude";

        Tmux.ensureSession();
        String w = "_usage_probe_" + ProcessHandle.current().pid();
        if (Tmux.t("new-window", "-d", "-t", Tmux.city(), "-n", w, bin + " usage").rc() != 0) {
            throw new Core.ExitException(Core.EX_REFUSED, "couldn't launch claude for /usage probe");
        }

        String cap = "";
        for (int i = 0; i < timeout * 5; i++) {
            cap = Tmux.capture(w);
            if (cap.contains("5-hour") || cap.contains("5h")) break;
            try { Thread.sleep(200); } catch (InterruptedException ignore) {}
        }
        cap = Tmux.capture(w);
        Tmux.killWindow(w);

        if (cap.isBlank()) throw new Core.ExitException(Core.EX_REFUSED, "couldn't reach Claude (no /usage output)");
        Integer five = pct(cap, "5-?h(?:our)?");
        Integer week = pct(cap, "[Ww]eek(?:ly)?");
        if (five == null || week == null) throw new Core.ExitException(Core.EX_GENERIC, "/usage format not recognized");
        System.out.printf("{\"five_hour_remaining_pct\":%d,\"weekly_remaining_pct\":%d}%n", five, week);
    }

    static Integer pct(String s, String prefix) {
        Matcher m = Pattern.compile(prefix + "[^%]*?(\\d+)%").matcher(s);
        return m.find() ? Integer.parseInt(m.group(1)) : null;
    }
}
