package gork;

import java.util.ArrayList;
import java.util.List;

/** YAML config read by shelling out to yq (reflection-free; native-image clean). */
public final class Cfg {
    static String loadPath() {
        String p = System.getenv("GORK_CONFIG");
        if (p == null || p.isEmpty()) p = System.getenv("HOME") + "/.config/gork/city.yaml";
        return p;
    }

    // Quote every segment so hyphens (claude-code) don't parse as subtraction.
    static String ypath(String... keys) {
        StringBuilder sb = new StringBuilder(".");
        for (String k : keys) sb.append("[\"").append(k).append("\"]");
        return sb.toString();
    }

    public static String get(String... keys) {
        return Core.shOut("yq", ypath(keys) + " // \"\"", loadPath()).strip();
    }

    public static List<String> list(String... keys) {
        String out = Core.shOut("yq", ypath(keys) + "[]", loadPath());
        List<String> r = new ArrayList<>();
        for (String ln : out.split("\n", -1)) {
            if (!ln.isBlank()) r.add(ln.strip());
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
