package gork;

import java.util.ArrayList;
import java.util.List;

/** claude-code adapter. No ~/.claude.json mutation (removed from SPEC); trust is
 *  in-pane via postSpawn auto-accepting the bypass-permissions dialog. */
public final class Cc implements Adapter {
    public String promptPath(String worktree) { return worktree + "/.gorkorch/.spawn/system-prompt.md"; }

    public List<String> buildArgv(String session, String prompt, String model) {
        String bin = Cfg.get("runtimes", "claude-code", "bin");
        if (bin.isEmpty()) bin = "claude";
        List<String> a = new ArrayList<>(List.of(bin, "--dangerously-skip-permissions", "--disallowedTools", "AskUserQuestion"));
        String settings = Cfg.get("runtimes", "claude-code", "settings");
        if (!settings.isEmpty()) { a.add("--settings"); a.add(Cfg.expandTilde(settings)); }
        a.add("--name"); a.add(session);
        a.add("--append-system-prompt-file"); a.add(prompt);
        for (String x : Cfg.list("runtimes", "claude-code", "extra_args")) if (!x.isEmpty()) a.add(x);  // §353
        if (!model.isEmpty()) { a.add("--model"); a.add(model); }
        return a;
    }

    public List<String> env() { return List.of("CLAUDE_CODE_ENABLE_PROMPT_SUGGESTION=false"); }

    public void postSpawn(String session, String worktree) {
        int timeout = 15;
        String t = System.getenv("GORK_AUTOACCEPT_TIMEOUT");
        if (t != null && !t.isEmpty()) {
            try { timeout = Integer.parseInt(t); } catch (NumberFormatException ignore) {}
        }
        for (int i = 0; i < timeout * 5; i++) {
            String cap = Tmux.capture(session);
            if (cap.contains("bypass permissions") || cap.contains("Bypass Permissions") || cap.contains("Do you want to proceed")) {
                Tmux.t("send-keys", "-t", session, "2", "Enter");
                return;
            }
            try { Thread.sleep(200); } catch (InterruptedException ignore) {}
        }
        System.err.println("gork: claude bypass-permissions dialog not seen within " + timeout + "s (continuing)");
    }
}
