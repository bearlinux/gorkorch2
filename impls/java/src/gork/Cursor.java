package gork;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** cursor adapter: prompt as a .cursor/rules/role.md rule (alwaysApply:true);
 *  bare cursor-agent TUI; per-project workspace trust. */
public final class Cursor implements Adapter {
    public String promptPath(String worktree) { return worktree + "/.cursor/rules/role.md"; }

    public void writePrompt(String role, String rolesDir, String worktree, String path) {
        try {
            File p = new File(path).getParentFile();
            if (p != null) p.mkdirs();
            Files.writeString(Path.of(path), "---\nalwaysApply: true\n---\n\n" + Prompt.composeString(role, rolesDir, worktree));
        } catch (Exception e) {
            throw new Core.ExitException(Core.EX_GENERIC, "cursor prompt: " + e.getMessage());
        }
    }

    public List<String> buildArgv(String session, String prompt, String model) {
        String bin = Cfg.get("runtimes", "cursor", "bin");
        if (bin.isEmpty()) bin = "cursor-agent";
        List<String> a = new ArrayList<>(List.of(bin));   // bare TUI; prompt is the rule file
        if (!model.isEmpty()) { a.add("--model"); a.add(model); }
        return a;
    }

    public void postSpawn(String session, String worktree) {
        String root = Prompt.envOr("GORK_CURSOR_ROOT", System.getenv("HOME") + "/.cursor");
        String san = worktree.replace('/', '_').replace(' ', '_');
        try {
            Files.createDirectories(Path.of(root, "projects", san));
            Files.writeString(Path.of(root, "projects", san, ".workspace-trusted"), "");
        } catch (Exception ignore) {}
    }

    public void waitInputReady(String session) {   // §358
        List<String> pats = Cfg.list("runtimes", "cursor", "input_ready_patterns");
        if (pats.isEmpty()) return;
        int timeout = 45;
        String t = System.getenv("GORK_INPUT_WAIT_TIMEOUT");
        if (t != null && !t.isEmpty()) {
            try { timeout = Integer.parseInt(t); } catch (NumberFormatException ignore) {}
        }
        for (int i = 0; i < timeout * 5; i++) {
            String cap = Tmux.capture(session);
            for (String p : pats) if (!p.isEmpty() && cap.contains(p)) return;
            try { Thread.sleep(200); } catch (InterruptedException ignore) {}
        }
    }
}
