package gork;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * System-prompt composition by plain concatenation of the configured layer files
 * (default order user -> city -> role -> repo), blank-line joined, no templating
 * (SPEC §3.2).
 */
public final class Prompt {
    private Prompt() {}

    static boolean fileExists(String p) {
        File f = new File(p);
        return f.exists() && f.isFile();
    }

    /** A .layer_files entry {name,path,relative_to?} for `name`, or null. */
    @SuppressWarnings("unchecked")
    static Map<String, Object> layerEntry(String name) {
        Object lf = Cfg.navigate("layer_files");
        if (lf instanceof List<?> l) {
            for (Object e : l) {
                if (e instanceof Map<?, ?> m && name.equals(String.valueOf(m.get("name")))) return (Map<String, Object>) m;
            }
        }
        return null;
    }

    /**
     * Resolve a layer name to a single file path (which may not exist). An explicit
     * .layer_files entry overrides the built-in location: path is used as-is when
     * absolute (/ or ~), else resolved against relative_to
     * (worktree|city_dir|role_dir|home|cwd). (SPEC §3.2)
     */
    static String layerPath(String name, String role, String rolesDir, String worktree) {
        Map<String, Object> entry = layerEntry(name);
        if (entry != null) {
            String p = String.valueOf(entry.getOrDefault("path", ""));
            if (p.startsWith("/") || p.startsWith("~")) return Cfg.expandTilde(p);
            String rel = String.valueOf(entry.getOrDefault("relative_to", ""));
            String base = switch (rel) {
                case "worktree" -> worktree;
                case "city_dir" -> Cfg.resolveCityDir();
                case "role_dir" -> rolesDir + "/" + role;
                case "home" -> Cfg.home();
                default -> System.getProperty("user.dir", ".");   // cwd (and the schema-guarded default)
            };
            return base + "/" + p;
        }
        return switch (name) {
            case "role" -> rolesDir + "/" + role + "/agents.md";
            case "repo" -> worktree + "/AGENTS.md";
            case "user" -> Cfg.xdgConfigHome() + "/gork/user.agents.md";
            case "city" -> Cfg.resolveCityDir() + "/city.agents.md";
            default -> "";   // custom layer with no entry -> skipped
        };
    }

    /** Selected layers for a role: per-role .roles.<role>.layers overrides .layers. */
    static List<String> layersFor(String role) {
        List<String> l = Cfg.list("roles", role, "layers");
        return l.isEmpty() ? Cfg.list("layers") : l;
    }

    static List<String> composePlan(String role, String rolesDir, String worktree) {
        List<String> out = new ArrayList<>();
        for (String name : layersFor(role)) {
            if (name.isEmpty()) continue;
            String p = layerPath(name, role, rolesDir, worktree);
            if (!p.isEmpty() && fileExists(p)) out.add("    " + name + "|" + p + "|yes");
            else out.add("    " + name + "|" + (p.isEmpty() ? "<none>" : p) + "|no");
        }
        return out;
    }

    /** Concatenate present layers (blank-line joined). Absent layers are skipped. */
    static String composeString(String role, String rolesDir, String worktree) {
        StringBuilder b = new StringBuilder();
        boolean first = true;
        for (String name : layersFor(role)) {
            if (name.isEmpty()) continue;
            String p = layerPath(name, role, rolesDir, worktree);
            if (p.isEmpty() || !fileExists(p)) continue;
            try {
                if (!first) b.append("\n");
                first = false;
                b.append(Files.readString(Path.of(p)));
            } catch (Exception ignore) {}
        }
        return b.toString();
    }

    static void composePrompt(String role, String rolesDir, String worktree, String out) {
        try {
            File parent = new File(out).getParentFile();
            if (parent != null) parent.mkdirs();
            Files.writeString(Path.of(out), composeString(role, rolesDir, worktree));
        } catch (Exception e) {
            throw new Core.ExitException(Core.EX_GENERIC, "compose prompt: " + e.getMessage());
        }
    }
}
