package gork;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.yaml.snakeyaml.DumperOptions;
import org.yaml.snakeyaml.Yaml;

/**
 * YAML read/emit + nested-map mutation helpers for the `config` command. Parses
 * a file into ordered Maps/Lists, applies idempotent never-delete merges, and
 * dumps block-style YAML that yq round-trips.
 */
public final class Yamls {
    private Yamls() {}

    static Yaml dumper() {
        DumperOptions o = new DumperOptions();
        o.setDefaultFlowStyle(DumperOptions.FlowStyle.BLOCK);
        o.setPrettyFlow(true);
        o.setIndent(2);
        return new Yaml(o);
    }

    /** Load a YAML file into a mutable ordered Map (empty/missing -> {}). */
    @SuppressWarnings("unchecked")
    static Map<String, Object> loadMap(String path) {
        Map<String, Object> m = new LinkedHashMap<>();
        try {
            Object loaded = new Yaml().load(Files.readString(Path.of(path)));
            if (loaded instanceof Map<?, ?> mm) {
                for (Map.Entry<?, ?> e : mm.entrySet()) m.put(String.valueOf(e.getKey()), deepMutable(e.getValue()));
            }
        } catch (Exception ignore) {
            // missing/unreadable -> empty
        }
        return m;
    }

    /** Deep-copy a parsed node into mutable LinkedHashMap / ArrayList structures. */
    @SuppressWarnings("unchecked")
    static Object deepMutable(Object v) {
        if (v instanceof Map<?, ?> m) {
            Map<String, Object> r = new LinkedHashMap<>();
            for (Map.Entry<?, ?> e : m.entrySet()) r.put(String.valueOf(e.getKey()), deepMutable(e.getValue()));
            return r;
        }
        if (v instanceof List<?> l) {
            List<Object> r = new java.util.ArrayList<>();
            for (Object e : l) r.add(deepMutable(e));
            return r;
        }
        return v;
    }

    /** Emit a tree as block-style YAML text. */
    static String dump(Map<String, Object> tree) {
        return dumper().dump(tree);
    }

    // ---- nested map mutation ---------------------------------------------

    /** Get-or-create a child map at key (creating an empty map if absent/non-map). */
    @SuppressWarnings("unchecked")
    static Map<String, Object> child(Map<String, Object> m, String key) {
        Object cur = m.get(key);
        if (cur instanceof Map<?, ?>) return (Map<String, Object>) cur;
        Map<String, Object> child = new LinkedHashMap<>();
        m.put(key, child);
        return child;
    }

    /** Set a scalar unconditionally. */
    static void set(Map<String, Object> m, String key, Object value) { m.put(key, value); }

    /** Set a scalar only if the key is currently absent/empty. */
    static void setIfUnset(Map<String, Object> m, String key, Object value) {
        Object cur = m.get(key);
        if (cur == null || String.valueOf(cur).isEmpty()) m.put(key, value);
    }

    static boolean hasKey(Map<String, Object> m, String key) { return m.containsKey(key); }

    /** Append a string to a list at key (creating the list); preserves order. */
    @SuppressWarnings("unchecked")
    static void appendToList(Map<String, Object> m, String key, String value) {
        Object cur = m.get(key);
        List<Object> l;
        if (cur instanceof List<?>) l = (List<Object>) cur;
        else { l = new java.util.ArrayList<>(); m.put(key, l); }
        l.add(value);
    }
}
