package gork;

import java.io.File;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * `gork config {city,repo,runtime}` — write/merge config (SPEC §2.9). Each write
 * is create-or-merge (never-delete, idempotent), schema-validated BEFORE write
 * (invalid -> exit 2), backed up to {@code <file>.bak}, and skippable with
 * --dry-run. Mirrors the bash impl's cmd_config* family. Replaces `setup`.
 */
public final class Config {
    private Config() {}

    // Resolved target of a repo/runtime write.
    private static String targetDir;
    private static String targetFile;

    public static void run(String[] args) {
        String noun = args.length > 0 ? args[0] : "";
        String[] rest = args.length > 1 ? java.util.Arrays.copyOfRange(args, 1, args.length) : new String[0];
        switch (noun) {
            case "-h", "--help" -> { System.out.print(Help.CONFIG); return; }
            case "city" -> city(rest);
            case "repo" -> repo(rest);
            case "runtime" -> runtime(rest);
            case "" -> throw new Core.ExitException(Core.EX_GENERIC, "usage: gork config {city,repo,runtime} <name> [...]");
            default -> throw new Core.ExitException(Core.EX_GENERIC,
                    "unknown config target: " + noun + " (expected city|repo|runtime)");
        }
    }

    // ---- helpers ----------------------------------------------------------

    /** Absolutize a path (tilde-expand, then anchor a relative path at $PWD). */
    static String abspath(String p) {
        String e = Cfg.expandTilde(p);
        if (e.startsWith("/")) return e;
        return System.getProperty("user.dir", ".") + "/" + e;
    }

    static String arg(String[] a, int i) {
        if (i >= a.length) throw new Core.ExitException(Core.EX_GENERIC, "missing value for " + a[i - 1]);
        return a[i];
    }

    /**
     * Create-or-merge: apply the mutation to the existing file's tree (or {}),
     * validate, then .bak + write. dry -> print the merged YAML and write nothing.
     */
    static void commit(String target, java.util.function.Consumer<Map<String, Object>> mutate,
                       String schema, boolean dry) {
        Map<String, Object> tree = Yamls.loadMap(target);
        mutate.accept(tree);
        List<String> errs = Schema.validate(tree, schema);
        if (!errs.isEmpty()) {
            for (String m : errs) System.err.println("gork: config: schema: " + m);
            throw new Core.ExitException(Core.EX_GENERIC, "config: merged config is schema-invalid (not written)");
        }
        String yaml = Yamls.dump(tree);
        if (dry) {
            System.out.printf("# merged %s (--dry-run, not written):%n", target);
            System.out.print(yaml);
            return;
        }
        try {
            File f = new File(target);
            if (f.getParentFile() != null) f.getParentFile().mkdirs();
            if (f.isFile()) Files.copy(f.toPath(), Path.of(target + ".bak"),
                    java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            Files.writeString(Path.of(target), yaml);
        } catch (Exception e) {
            throw new Core.ExitException(Core.EX_GENERIC, "config: write failed: " + e.getMessage());
        }
    }

    // ---- registry (<cities-file>) ----------------------------------------

    /** Append a city-dir to .cities (idempotent), set .default if unset. */
    @SuppressWarnings("unchecked")
    static void registryAdd(String dir, boolean dry) {
        commit(Cfg.citiesFile(), tree -> {
            Object cur = tree.get("cities");
            List<Object> cities;
            if (cur instanceof List<?>) cities = (List<Object>) cur;
            else { cities = new ArrayList<>(); tree.put("cities", cities); }
            boolean has = false;
            for (Object c : cities) if (dir.equals(String.valueOf(c))) { has = true; break; }
            if (!has) cities.add(dir);
            Yamls.setIfUnset(tree, "default", dir);
        }, "cities.schema.json", dry);
    }

    /** Count registered cities (0 if no registry). */
    static int registeredCount() {
        String cf = Cfg.citiesFile();
        if (!new File(cf).isFile()) return 0;
        Object root = Cfg.loadYaml(cf);
        if (root instanceof Map<?, ?> m && m.get("cities") instanceof List<?> l) return l.size();
        return 0;
    }

    /** First registered city-dir path (tilde-expanded), or null. */
    static String firstRegistered() {
        Object root = Cfg.loadYaml(Cfg.citiesFile());
        if (root instanceof Map<?, ?> m && m.get("cities") instanceof List<?> l && !l.isEmpty())
            return Cfg.expandTilde(String.valueOf(l.get(0)));
        return null;
    }

    /** Map a city name to its registered city-dir by matching .city in each city.yaml. */
    static String cityDirByName(String name) {
        String cf = Cfg.citiesFile();
        if (!new File(cf).isFile()) throw new Core.ExitException(Core.EX_REFUSED, "no city registry; cannot resolve --city " + name);
        Object root = Cfg.loadYaml(cf);
        String match = null;
        if (root instanceof Map<?, ?> m && m.get("cities") instanceof List<?> l) {
            for (Object d : l) {
                String dd = Cfg.expandTilde(String.valueOf(d));
                Object cy = Cfg.loadYaml(dd + "/city.yaml");
                if (cy instanceof Map<?, ?> cm && name.equals(String.valueOf(cm.get("city")))) match = dd;
            }
        }
        if (match == null) throw new Core.ExitException(Core.EX_REFUSED, "no registered city named: " + name);
        return match;
    }

    /**
     * Resolve the target city for `config repo`/`config runtime` (like spawn).
     * Refuses (exit 3) when 2+ cities are registered and none is pinned by
     * --city/--city-dir, env, or CWD discovery.
     */
    static void resolveTarget(String cname, String cdir) {
        if (cdir != null && !cdir.isEmpty()) { targetDir = abspath(cdir); targetFile = targetDir + "/city.yaml"; return; }
        if (cname != null && !cname.isEmpty()) { targetDir = cityDirByName(cname); targetFile = targetDir + "/city.yaml"; return; }
        String cf = System.getenv("GORK_CITY_FILE");
        if (cf != null && !cf.isEmpty()) {
            targetFile = cf;
            File p = new File(cf).getAbsoluteFile().getParentFile();
            targetDir = p == null ? "/" : p.getPath();
            return;
        }
        String cd = System.getenv("GORK_CITY_DIR");
        if (cd != null && !cd.isEmpty()) { targetDir = cd; targetFile = targetDir + "/city.yaml"; return; }
        String d = Cfg.discoverCityDir();
        if (d != null) { targetDir = d; targetFile = d + "/city.yaml"; return; }
        int n = registeredCount();
        if (n >= 2) throw new Core.ExitException(Core.EX_REFUSED,
                "ambiguous target city (" + n + " registered, none pinned); pass --city/--city-dir or set GORK_CITY_DIR/GORK_CITY_FILE");
        if (n == 1) { targetDir = firstRegistered(); targetFile = targetDir + "/city.yaml"; return; }
        targetDir = Cfg.xdgCityDir(); targetFile = targetDir + "/city.yaml";
    }

    // ---- examples deploy --------------------------------------------------

    /** Deploy the bundled example configs + role set into a city-dir (idempotent). */
    static void deployExamples(String cityDir) {
        // config/ beside the binary (symlink target) wins; else the embedded copy.
        String cfgDir = exampleDirBesideBinary();
        if (cfgDir != null) {
            copyIfAbsent(cfgDir + "/city.example.yaml", cityDir + "/city.example.yaml");
            copyIfAbsent(cfgDir + "/cities.example.yaml", cityDir + "/cities.example.yaml");
            copyTreeIfAbsent(new File(cfgDir, "roles"), new File(cityDir, "roles"));
        } else if (!deployEmbedded(cityDir)) {
            System.err.println("gork: no example config to deploy (no config/ beside the gork binary and none embedded)");
        }
    }

    /** Locate config/ beside the (real) binary via the roles-dir resolver, or null. */
    static String exampleDirBesideBinary() {
        String rolesDir = Spawn.resolveRolesDir("");      // .../config/roles
        File cfg = new File(rolesDir).getParentFile();    // .../config
        if (cfg != null && new File(cfg, "city.example.yaml").isFile()) return cfg.getPath();
        return null;
    }

    /** Deploy the example tree embedded in the binary (classpath /config/, by /config/.manifest). */
    static boolean deployEmbedded(String cityDir) {
        InputStream mf = Config.class.getResourceAsStream("/config/.manifest");
        if (mf == null) return false;
        try (java.io.BufferedReader r = new java.io.BufferedReader(new java.io.InputStreamReader(mf))) {
            String rel;
            while ((rel = r.readLine()) != null) {
                rel = rel.trim();
                if (rel.isEmpty()) continue;
                // Map example resources to their deploy names (schema/ stays embedded-only).
                if (rel.startsWith("schema/")) continue;
                File dst = new File(cityDir, rel);
                if (dst.exists()) continue;
                try (InputStream in = Config.class.getResourceAsStream("/config/" + rel)) {
                    if (in == null) continue;
                    if (dst.getParentFile() != null) dst.getParentFile().mkdirs();
                    Files.copy(in, dst.toPath());
                }
            }
        } catch (Exception e) {
            return false;
        }
        return true;
    }

    static void copyIfAbsent(String src, String dst) {
        try {
            if (new File(dst).exists() || !new File(src).exists()) return;
            File p = new File(dst).getParentFile();
            if (p != null) p.mkdirs();
            Files.copy(Path.of(src), Path.of(dst));
        } catch (Exception ignore) {}
    }

    static void copyTreeIfAbsent(File src, File dst) {
        if (!src.isDirectory()) return;
        File[] kids = src.listFiles();
        if (kids == null) return;
        for (File k : kids) {
            File d = new File(dst, k.getName());
            try {
                if (k.isDirectory()) { d.mkdirs(); copyTreeIfAbsent(k, d); }
                else if (!d.exists()) { if (d.getParentFile() != null) d.getParentFile().mkdirs(); Files.copy(k.toPath(), d.toPath()); }
            } catch (Exception ignore) {}
        }
    }

    // ---- config city ------------------------------------------------------

    static void city(String[] a) {
        String name = "", cliCityDir = "", defaultRuntime = "";
        boolean noExamples = false, noRegister = false, force = false, dry = false;
        for (int i = 0; i < a.length; i++) {
            switch (a[i]) {
                case "-h", "--help" -> { System.out.print(Help.CONFIG); return; }
                case "--city-dir" -> cliCityDir = arg(a, ++i);
                case "--default-runtime" -> defaultRuntime = arg(a, ++i);
                case "--no-examples" -> noExamples = true;
                case "--no-register" -> noRegister = true;
                case "--force" -> force = true;
                case "--dry-run" -> dry = true;
                default -> {
                    if (a[i].startsWith("-")) throw new Core.ExitException(Core.EX_GENERIC, "unknown config city option: " + a[i]);
                    if (!name.isEmpty()) throw new Core.ExitException(Core.EX_GENERIC, "unexpected argument: " + a[i]);
                    name = a[i];
                }
            }
        }
        if (name.isEmpty()) throw new Core.ExitException(Core.EX_GENERIC,
                "usage: gork config city <name> [--city-dir DIR] [--default-runtime NAME] [--no-examples] [--no-register] [--force] [--dry-run]");

        String cityDir = abspath(cliCityDir.isEmpty() ? Cfg.xdgCityDir() + "/" + name : cliCityDir);
        String file = cityDir + "/city.yaml";

        // Clobber guard: renaming an already-set, differing .city needs --force.
        if (new File(file).isFile()) {
            Object cy = Cfg.loadYaml(file);
            if (cy instanceof Map<?, ?> cm) {
                Object curObj = cm.get("city");
                String cur = curObj == null ? "" : String.valueOf(curObj);
                if (!cur.isEmpty() && !cur.equals(name) && !force) {
                    throw new Core.ExitException(Core.EX_REFUSED,
                            file + " already names city '" + cur + "'; use --force to rename to '" + name + "'");
                }
            }
        }

        final String fName = name, fDr = defaultRuntime;
        java.util.function.Consumer<Map<String, Object>> mutate = tree -> {
            tree.put("city", fName);
            if (!fDr.isEmpty()) tree.put("default_runtime", fDr);
        };

        if (dry) { commit(file, mutate, "city.schema.json", true); return; }

        new File(cityDir, "mirrors").mkdirs();
        new File(cityDir, "worktrees").mkdirs();
        new File(cityDir, "roles").mkdirs();
        if (!noExamples) deployExamples(cityDir);
        commit(file, mutate, "city.schema.json", false);
        if (!noRegister) registryAdd(cityDir, false);
        System.err.println("gork: city '" + name + "' configured at " + cityDir + (noRegister ? " (unregistered)" : ""));
    }

    // ---- config repo ------------------------------------------------------

    static void repo(String[] a) {
        String name = "", path = "", branch = "", forge = "", cliCity = "", cliCityDir = "";
        boolean setDefault = false, noMirror = false, dry = false;
        for (int i = 0; i < a.length; i++) {
            switch (a[i]) {
                case "-h", "--help" -> { System.out.print(Help.CONFIG); return; }
                case "--path" -> path = arg(a, ++i);
                case "--branch" -> branch = arg(a, ++i);
                case "--forge-url" -> forge = arg(a, ++i);
                case "--default" -> setDefault = true;
                case "--no-mirror" -> noMirror = true;
                case "--city" -> cliCity = arg(a, ++i);
                case "--city-dir" -> cliCityDir = arg(a, ++i);
                case "--dry-run" -> dry = true;
                default -> {
                    if (a[i].startsWith("-")) throw new Core.ExitException(Core.EX_GENERIC, "unknown config repo option: " + a[i]);
                    if (!name.isEmpty()) throw new Core.ExitException(Core.EX_GENERIC, "unexpected argument: " + a[i]);
                    name = a[i];
                }
            }
        }
        if (name.isEmpty()) throw new Core.ExitException(Core.EX_GENERIC,
                "usage: gork config repo <name> --path PATH [--branch NAME] [--forge-url URL] [--default] [--no-mirror] [--city NAME | --city-dir DIR] [--dry-run]");

        resolveTarget(cliCity, cliCityDir);
        String file = targetFile;

        boolean isNew = true;
        Object existing = Cfg.loadYaml(file);
        if (existing instanceof Map<?, ?> em && em.get("repos") instanceof Map<?, ?> rm && rm.containsKey(name)) isNew = false;
        if (isNew && path.isEmpty()) throw new Core.ExitException(Core.EX_REFUSED, "new repo '" + name + "' requires --path");

        // Branch: explicit --branch, else (new repo) the checkout's HEAD, else master.
        String br = branch;
        if (br.isEmpty() && isNew) {
            br = Core.sh(List.of("git", "-C", Cfg.expandTilde(path), "symbolic-ref", "--short", "HEAD")).out().strip();
            if (br.isEmpty()) br = "master";
        }

        final String fName = name, fPath = path, fBr = br, fForge = forge;
        final boolean fSetDefault = setDefault;
        java.util.function.Consumer<Map<String, Object>> mutate = tree -> {
            Map<String, Object> repos = Yamls.child(tree, "repos");
            Map<String, Object> rec = Yamls.child(repos, fName);
            if (!fPath.isEmpty()) rec.put("path", Cfg.expandTilde(fPath));
            if (!fBr.isEmpty()) rec.put("default_branch", fBr);
            if (!fForge.isEmpty()) rec.put("forge_url", fForge);
            if (fSetDefault) tree.put("default_repo", fName);
            else Yamls.setIfUnset(tree, "default_repo", fName);
        };

        commit(file, mutate, "city.schema.json", dry);
        if (dry) return;

        // Best-effort mirror under the target city-dir (SHOULD; skip with --no-mirror).
        if (!noMirror && !path.isEmpty()) {
            String pp = Cfg.expandTilde(path);
            if (new File(pp).isDirectory()) {
                try { Git.ensureMirrorIn(targetDir, name, pp); }
                catch (Exception e) { System.err.println("gork: mirror setup failed for " + name + " (continuing)"); }
            }
        }
        System.err.println("gork: repo '" + name + "' configured in " + file);
    }

    // ---- config runtime ---------------------------------------------------

    static void runtime(String[] a) {
        String name = "", bin = "", model = "", cliCity = "", cliCityDir = "";
        boolean dry = false;
        List<String> xargs = new ArrayList<>();
        List<String> xenvs = new ArrayList<>();
        for (int i = 0; i < a.length; i++) {
            switch (a[i]) {
                case "-h", "--help" -> { System.out.print(Help.CONFIG); return; }
                case "--bin" -> bin = arg(a, ++i);
                case "--default-model" -> model = arg(a, ++i);
                case "--extra-arg" -> xargs.add(arg(a, ++i));
                case "--extra-env" -> xenvs.add(arg(a, ++i));
                case "--city" -> cliCity = arg(a, ++i);
                case "--city-dir" -> cliCityDir = arg(a, ++i);
                case "--dry-run" -> dry = true;
                default -> {
                    if (a[i].startsWith("-")) throw new Core.ExitException(Core.EX_GENERIC, "unknown config runtime option: " + a[i]);
                    if (!name.isEmpty()) throw new Core.ExitException(Core.EX_GENERIC, "unexpected argument: " + a[i]);
                    name = a[i];
                }
            }
        }
        if (name.isEmpty()) throw new Core.ExitException(Core.EX_GENERIC,
                "usage: gork config runtime <name> [--bin PATH] [--default-model ID] [--extra-arg ARG] [--extra-env K=V] [--city NAME | --city-dir DIR] [--dry-run]");

        resolveTarget(cliCity, cliCityDir);
        String file = targetFile;

        final String fName = name, fBin = bin, fModel = model;
        final List<String> fArgs = xargs, fEnvs = xenvs;
        java.util.function.Consumer<Map<String, Object>> mutate = tree -> {
            Map<String, Object> runtimes = Yamls.child(tree, "runtimes");
            Map<String, Object> rec = Yamls.child(runtimes, fName);
            if (!fBin.isEmpty()) rec.put("bin", fBin);             // --bin defaults to the name at read-time
            if (!fModel.isEmpty()) rec.put("default_model", fModel);
            for (String x : fArgs) Yamls.appendToList(rec, "extra_args", x);
            if (!fEnvs.isEmpty()) {
                Map<String, Object> ee = Yamls.child(rec, "extra_env");
                for (String kv : fEnvs) {
                    int eq = kv.indexOf('=');
                    String k = eq < 0 ? kv : kv.substring(0, eq);
                    String v = eq < 0 ? "" : kv.substring(eq + 1);
                    ee.put(k, v);
                }
            }
        };

        commit(file, mutate, "city.schema.json", dry);
        if (!dry) System.err.println("gork: runtime '" + name + "' configured in " + file);
    }
}
