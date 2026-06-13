package gork;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;

public final class Setup {
    public static void run(String[] args) {
        for (int i = 0; i < args.length; i++) {
            switch (args[i]) {
                case "--runtime", "--model" -> { if (i + 1 < args.length) i++; }
                default -> { /* --city/--rig accepted, optional */ }
            }
        }
        String cityDir = Prompt.envOr("GORK_CITY_DIR", Cfg.expandTilde(Cfg.get("city_dir")));
        if (cityDir.isEmpty()) cityDir = System.getenv("HOME") + "/.local/share/gork";
        try {
            Files.createDirectories(Path.of(cityDir, "mirrors"));
            Files.createDirectories(Path.of(cityDir, "worktrees"));
            Files.createDirectories(Path.of(cityDir, "roles"));
            String cfgDir = new File(Spawn.resolveRolesDir("")).getParent();   // .../config
            copyIfAbsent(cfgDir + "/city.example.yaml", cityDir + "/city.example.yaml");
            copyIfAbsent(cfgDir + "/rig.example.yaml", cityDir + "/rig.example.yaml");
            copyTreeIfAbsent(new File(cfgDir, "roles"), new File(cityDir, "roles"));
        } catch (Exception e) {
            throw new Core.ExitException(Core.EX_GENERIC, "setup: " + e.getMessage());
        }
        String repo = Cfg.get("default_repo");
        if (!repo.isEmpty()) {
            String main = Cfg.expandTilde(Cfg.get("repos", repo, "path"));
            if (!main.isEmpty() && new File(main).isDirectory()) Git.ensureMirror(repo, main);
        }
        System.err.println("gork: setup complete in " + cityDir);
    }

    static void copyIfAbsent(String src, String dst) throws Exception {
        if (new File(dst).exists() || !new File(src).exists()) return;
        Files.copy(Path.of(src), Path.of(dst));
    }

    static void copyTreeIfAbsent(File src, File dst) throws Exception {
        if (!src.isDirectory()) return;
        File[] kids = src.listFiles();
        if (kids == null) return;
        for (File k : kids) {
            File d = new File(dst, k.getName());
            if (k.isDirectory()) { d.mkdirs(); copyTreeIfAbsent(k, d); }
            else if (!d.exists()) { d.getParentFile().mkdirs(); Files.copy(k.toPath(), d.toPath()); }
        }
    }
}
