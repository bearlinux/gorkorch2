package gork;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

public final class Prompt {
    static String envOr(String k, String def) {
        String v = System.getenv(k);
        return (v != null && !v.isEmpty()) ? v : def;
    }

    static boolean fileExists(String p) {
        File f = new File(p);
        return f.exists() && f.isFile();
    }

    static String layerPath(String name, String role, String rolesDir, String worktree) {
        switch (name) {
            case "role":
                return rolesDir + "/" + role + "/agents.md";
            case "repo":
                return worktree + "/AGENTS.md";
            case "user": {
                String p = Cfg.get("layer_files", "user");
                return !p.isEmpty() ? Cfg.expandTilde(p) : System.getenv("HOME") + "/.config/gork/user.agents.md";
            }
            case "city": {
                String p = Cfg.get("layer_files", "city");
                return !p.isEmpty() ? Cfg.expandTilde(p) : envOr("GORK_CITY_DIR", ".") + "/city.agents.md";
            }
            default: {
                String p = Cfg.get("layer_files", name);
                return p.isEmpty() ? "" : Cfg.expandTilde(p);
            }
        }
    }

    static List<String> composePlan(String role, String rolesDir, String worktree) {
        List<String> out = new ArrayList<>();
        for (String name : Cfg.list("layers")) {
            String p = layerPath(name, role, rolesDir, worktree);
            if (!p.isEmpty() && fileExists(p)) {
                out.add("    " + name + "|" + p + "|yes");
            } else {
                out.add("    " + name + "|" + (p.isEmpty() ? "<none>" : p) + "|no");
            }
        }
        return out;
    }

    static void composePrompt(String role, String rolesDir, String worktree, String out) {
        try {
            File parent = new File(out).getParentFile();
            if (parent != null) parent.mkdirs();
            StringBuilder b = new StringBuilder();
            boolean first = true;
            for (String name : Cfg.list("layers")) {
                String p = layerPath(name, role, rolesDir, worktree);
                if (p.isEmpty() || !fileExists(p)) continue;
                if (!first) b.append("\n");
                first = false;
                b.append(Files.readString(Path.of(p)));
            }
            Files.writeString(Path.of(out), b.toString());
        } catch (Exception e) {
            throw new Core.ExitException(Core.EX_GENERIC, "compose prompt: " + e.getMessage());
        }
    }
}
