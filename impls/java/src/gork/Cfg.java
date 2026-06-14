package gork;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.yaml.snakeyaml.Yaml;

/**
 * YAML config, parsed with embedded SnakeYAML (no runtime yq dependency).
 *
 * The active config is {@code <city-dir>/city.yaml}, located by a resolution
 * chain (SPEC §3.1, first hit wins): GORK_CITY_FILE > GORK_CITY_DIR > CWD
 * discovery (nearest city.yaml at/above $PWD) > the {@code <cities-file>}
 * default > the XDG fallback. The legacy GORK_CONFIG is retired.
 */
public final class Cfg {
    private Cfg() {}

    private static Map<String, Object> RAW;
    private static String LOADED_FROM;   // path the RAW cache was loaded from

    // ---- path helpers -----------------------------------------------------

    public static String expandTilde(String p) {
        if (p == null) return "";
        if (p.equals("~")) return home();
        if (p.startsWith("~/")) return home() + p.substring(1);
        return p;
    }

    static String home() {
        String h = System.getenv("HOME");
        return h == null ? "" : h;
    }

    static String envOr(String k, String def) {
        String v = System.getenv(k);
        return (v != null && !v.isEmpty()) ? v : def;
    }

    /** Host registry of city-dir paths (a list + a default). */
    static String citiesFile() {
        String f = System.getenv("GORK_CITIES_FILE");
        if (f != null && !f.isEmpty()) return f;
        return xdgConfigHome() + "/gork/cities.yaml";
    }

    static String xdgConfigHome() {
        return envOr("XDG_CONFIG_HOME", home() + "/.config");
    }

    static String xdgDataHome() {
        return envOr("XDG_DATA_HOME", home() + "/.local/share");
    }

    /** XDG fallback city-dir, used when nothing else pins one. */
    static String xdgCityDir() {
        return xdgDataHome() + "/gork";
    }

    // ---- active-config resolution (SPEC §3.1) -----------------------------

    /** Walk up from $PWD for the nearest dir holding city.yaml (git/.git-style). */
    static String discoverCityDir() {
        File d = new File(System.getProperty("user.dir", ".")).getAbsoluteFile();
        while (d != null) {
            if (new File(d, "city.yaml").isFile()) return d.getPath();
            d = d.getParentFile();
        }
        return null;
    }

    /** The registry default city-dir ({@code <cities-file>} .default), tilde-expanded. */
    static String registryDefaultDir() {
        String cf = citiesFile();
        if (!new File(cf).isFile()) return null;
        Object root = loadYaml(cf);
        if (root instanceof Map<?, ?> m) {
            Object d = m.get("default");
            if (d != null && !String.valueOf(d).isEmpty()) return expandTilde(String.valueOf(d));
        }
        return null;
    }

    /** Resolve the active city-dir (holds city.yaml + worktrees/ + mirrors/). */
    public static String resolveCityDir() {
        String f = System.getenv("GORK_CITY_FILE");
        if (f != null && !f.isEmpty()) {
            File p = new File(f).getAbsoluteFile().getParentFile();
            return p == null ? "/" : p.getPath();
        }
        String dir = System.getenv("GORK_CITY_DIR");
        if (dir != null && !dir.isEmpty()) return dir;
        String d = discoverCityDir();
        if (d != null) return d;
        d = registryDefaultDir();
        if (d != null) return d;
        return xdgCityDir();
    }

    /** Resolve the active city.yaml path (what get/list/envLines read). */
    public static String configFile() {
        String f = System.getenv("GORK_CITY_FILE");
        if (f != null && !f.isEmpty()) return f;
        return resolveCityDir() + "/city.yaml";
    }

    // ---- YAML loading -----------------------------------------------------

    static Object loadYaml(String path) {
        try {
            return new Yaml().load(Files.readString(Path.of(path)));
        } catch (Exception e) {
            return null;
        }
    }

    @SuppressWarnings("unchecked")
    private static synchronized Map<String, Object> raw() {
        String path = configFile();
        if (RAW != null && path.equals(LOADED_FROM)) return RAW;
        Map<String, Object> m = new java.util.LinkedHashMap<>();
        Object loaded = loadYaml(path);
        if (loaded instanceof Map<?, ?> mm) {
            for (Map.Entry<?, ?> e : mm.entrySet()) m.put(String.valueOf(e.getKey()), e.getValue());
        }
        RAW = m;
        LOADED_FROM = path;
        return RAW;
    }

    // ---- navigation -------------------------------------------------------

    /** Navigate the active config tree by key path; returns the raw node or null. */
    static Object navigate(String... keys) {
        Object cur = raw();
        for (String k : keys) {
            if (!(cur instanceof Map<?, ?> mm)) return null;
            cur = mm.get(k);
        }
        return cur;
    }

    static String scalar(Object v) {
        if (v == null) return "";
        if (v instanceof Boolean b) return b ? "true" : "false";
        return String.valueOf(v);
    }

    /** Scalar by key path; missing -> "". */
    public static String get(String... keys) { return scalar(navigate(keys)); }

    /** Array elements (one per line) by key path. */
    public static List<String> list(String... keys) {
        List<String> r = new ArrayList<>();
        if (navigate(keys) instanceof List<?> l) for (Object e : l) r.add(scalar(e));
        return r;
    }

    /** Map -> KEY=VALUE lines by key path (missing map -> empty). */
    public static List<String> envLines(String... keys) {
        List<String> r = new ArrayList<>();
        if (navigate(keys) instanceof Map<?, ?> m) {
            for (Map.Entry<?, ?> e : m.entrySet()) r.add(e.getKey() + "=" + scalar(e.getValue()));
        }
        return r;
    }

    /** Whether the active config has a key under .runtimes.<name>.bin. */
    static boolean runtimeBinSet(String name) {
        return !get("runtimes", name, "bin").isEmpty();
    }

    /** cli wins, else config path, else default. */
    public static String resolve(String cli, String def, String... keys) {
        if (cli != null && !cli.isEmpty()) return cli;
        String v = get(keys);
        return v.isEmpty() ? def : v;
    }
}
