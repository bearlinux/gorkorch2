package gork;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.yaml.snakeyaml.Yaml;

/** YAML config parsed with embedded SnakeYAML (no runtime yq dependency). */
public final class Cfg {
    private static Map<String, Object> RAW;

    @SuppressWarnings("unchecked")
    private static synchronized Map<String, Object> raw() {
        if (RAW != null) return RAW;
        String p = System.getenv("GORK_CONFIG");
        if (p == null || p.isEmpty()) p = System.getenv("HOME") + "/.config/gork/city.yaml";
        Map<String, Object> m = new LinkedHashMap<>();
        try {
            Object loaded = new Yaml().load(Files.readString(Path.of(p)));
            if (loaded instanceof Map<?, ?> mm) {
                for (Map.Entry<?, ?> e : mm.entrySet()) m.put(String.valueOf(e.getKey()), e.getValue());
            }
        } catch (Exception ignore) {
            // missing/unreadable config -> empty map (callers default)
        }
        RAW = m;
        return RAW;
    }

    private static Object navigate(String... keys) {
        Object cur = raw();
        for (String k : keys) {
            if (!(cur instanceof Map<?, ?> mm)) return null;
            cur = mm.get(k);
        }
        return cur;
    }

    private static String scalar(Object v) {
        if (v == null) return "";
        if (v instanceof Boolean b) return b ? "true" : "false";
        return String.valueOf(v);
    }

    public static String get(String... keys) { return scalar(navigate(keys)); }

    public static List<String> list(String... keys) {
        List<String> r = new ArrayList<>();
        if (navigate(keys) instanceof List<?> l) {
            for (Object e : l) r.add(scalar(e));
        }
        return r;
    }

    // §344: navigate to a map and return KEY=VALUE lines.
    public static List<String> envLines(String... keys) {
        List<String> r = new ArrayList<>();
        if (navigate(keys) instanceof Map<?, ?> m) {
            for (Map.Entry<?, ?> e : m.entrySet()) r.add(e.getKey() + "=" + scalar(e.getValue()));
        }
        return r;
    }

    public static String resolve(String cli, String def, String... keys) {
        if (cli != null && !cli.isEmpty()) return cli;
        String v = get(keys);
        return v.isEmpty() ? def : v;
    }

    public static String expandTilde(String p) {
        if (p == null) return "";
        if (p.startsWith("~")) return System.getenv("HOME") + p.substring(1);
        return p;
    }
}
