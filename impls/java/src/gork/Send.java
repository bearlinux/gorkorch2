package gork;

import java.util.ArrayList;
import java.util.List;

public final class Send {
    public static void run(String[] args) {
        boolean force = false;
        List<String> pos = new ArrayList<>();
        for (int i = 0; i < args.length; i++) {
            String a = args[i];
            if (a.equals("--force-mid-turn")) {
                force = true;
            } else if (a.equals("--")) {
                for (int j = i + 1; j < args.length; j++) pos.add(args[j]);
                break;
            } else if (a.startsWith("-")) {
                throw new Core.ExitException(Core.EX_GENERIC, "unknown send option: " + a);
            } else {
                pos.add(a);
            }
        }
        if (pos.size() < 2 || pos.get(0).isEmpty() || pos.get(1).isEmpty()) {
            throw new Core.ExitException(Core.EX_GENERIC, "usage: gork send <session> <text>");
        }
        String session = pos.get(0), text = pos.get(1);

        Tmux.WinResolve wr = Tmux.resolveWindow(session);
        if (wr.code() != 0) {
            throw new Core.ExitException(Core.EX_NOTFOUND, "session not found or ambiguous: " + session);
        }
        String win = wr.name();

        String role = Naming.parseSession(win)[0];
        String runtime = Cfg.get("roles", role, "runtime");
        if (runtime.isEmpty()) runtime = Cfg.get("default_runtime");

        if (!force && Classify.paneState(win, runtime).equals("running")) {
            String snip = Tmux.capture(win).replace("\n", " ").strip();
            if (snip.length() > 80) snip = snip.substring(snip.length() - 80);
            throw new Core.ExitException(Core.EX_REFUSED, "refused: " + win + " is mid-turn (" + snip + "); use --force-mid-turn");
        }
        Tmux.pasteInject(win, text);
    }
}
