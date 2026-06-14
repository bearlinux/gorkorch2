package gork;

import java.io.File;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Spawn-time context (SPEC §2.1): the {@code ${var}} interpolation scalars, the
 * effective runtime record (runtime ⊕ role runtime_overrides), and hook
 * execution. Mirrors the bash impl's lib/spawn_ctx.sh.
 */
public final class SpawnCtx {
    /** Documented interpolation scalars. */
    final Map<String, String> vars = new LinkedHashMap<>();
    /** Effective runtime record (a Map tree): runtime merged with role overrides. */
    final Map<String, Object> eff;
    final String role, slug, session, city;

    SpawnCtx(Map<String, Object> eff, String role, String slug, String session, String city) {
        this.eff = eff;
        this.role = role;
        this.slug = slug;
        this.session = session;
        this.city = city;
    }

    // ---- effective runtime (runtime ⊕ role runtime_overrides) -------------

    /**
     * Scalars & lists REPLACE; maps (extra_env) SHALLOW-MERGE — exactly yq's `*`
     * deep-merge semantics for a one-level override of a runtime record.
     */
    @SuppressWarnings("unchecked")
    static Map<String, Object> computeEffective(String runtime, String role) {
        Map<String, Object> rt = mapAt("runtimes", runtime);
        Map<String, Object> ov = mapAt("roles", role, "runtime_overrides");
        Map<String, Object> out = new LinkedHashMap<>(rt);
        for (Map.Entry<String, Object> e : ov.entrySet()) {
            Object base = out.get(e.getKey());
            Object over = e.getValue();
            if (base instanceof Map<?, ?> bm && over instanceof Map<?, ?> om) {
                Map<String, Object> merged = new LinkedHashMap<>((Map<String, Object>) bm);
                for (Map.Entry<?, ?> oe : om.entrySet()) merged.put(String.valueOf(oe.getKey()), oe.getValue());
                out.put(e.getKey(), merged);
            } else {
                out.put(e.getKey(), over);     // scalars & lists replace
            }
        }
        return out;
    }

    @SuppressWarnings("unchecked")
    static Map<String, Object> mapAt(String... keys) {
        Object n = Cfg.navigate(keys);
        return (n instanceof Map<?, ?> m) ? (Map<String, Object>) m : new LinkedHashMap<>();
    }

    // ---- effective-runtime accessors -------------------------------------

    String rtGet(String key) {
        Object v = eff.get(key);
        return Cfg.scalar(v);
    }

    List<String> rtList(String key) {
        List<String> r = new ArrayList<>();
        if (eff.get(key) instanceof List<?> l) for (Object e : l) r.add(Cfg.scalar(e));
        return r;
    }

    /** extra_env as ordered KEY=VALUE pairs (values NOT yet interpolated). */
    List<String[]> rtEnvPairs() {
        List<String[]> r = new ArrayList<>();
        if (eff.get("extra_env") instanceof Map<?, ?> m) {
            for (Map.Entry<?, ?> e : m.entrySet()) r.add(new String[]{String.valueOf(e.getKey()), Cfg.scalar(e.getValue())});
        }
        return r;
    }

    // ---- ${var} interpolation (SPEC §2.1) --------------------------------

    /** Look up an interpolation var: documented scalar first, then a real env var. */
    String lookup(String name) {
        if (vars.containsKey(name)) return vars.get(name);
        String v = System.getenv(name);
        return v;   // null if absent -> unknown
    }

    /** Interpolate ${var}; $$ -> $, $${ -> ${. Unknown ${var} aborts (exit 2). */
    String interp(String s) {
        StringBuilder out = new StringBuilder();
        int i = 0, n = s.length();
        while (i < n) {
            char ch = s.charAt(i);
            if (ch == '$') {
                char nx = (i + 1 < n) ? s.charAt(i + 1) : '\0';
                if (nx == '$') { out.append('$'); i += 2; continue; }
                if (nx == '{') {
                    int close = s.indexOf('}', i + 2);
                    if (close < 0) throw new Core.ExitException(Core.EX_GENERIC, "unterminated ${ in: " + s);
                    String name = s.substring(i + 2, close);
                    String val = lookup(name);
                    if (val == null) throw new Core.ExitException(Core.EX_GENERIC, "unknown ${" + name + "} in: " + s);
                    out.append(val);
                    i = close + 1;
                    continue;
                }
                out.append('$'); i += 1; continue;
            }
            out.append(ch); i += 1;
        }
        return out.toString();
    }

    // ---- hooks (SPEC §2.1) ------------------------------------------------

    /** A one-line display of a hook (script + interpolated args) for --dry-run, or "". */
    String hookDisplay(String key) {
        Object h = eff.get(key);
        if (h instanceof String s) return s;
        if (h instanceof Map<?, ?> m) {
            String script = Cfg.scalar(m.get("script"));
            StringBuilder out = new StringBuilder(script);
            if (m.get("args") instanceof List<?> args) {
                for (Object a : args) out.append(' ').append(interp(String.valueOf(a)));
            }
            return out.toString();
        }
        return "";
    }

    /**
     * Run a per-runtime hook. Identity env is exported; {script,args} args are
     * ${var}-interpolated. Returns the hook's exit status (0 == ok / no hook).
     */
    int runHook(String key, String cwd) {
        Object h = eff.get(key);
        if (h instanceof String s) {
            if (s.isEmpty()) return 0;
            return exec(List.of("bash", "-c", s), cwd);
        }
        if (h instanceof Map<?, ?> m) {
            String script = Cfg.scalar(m.get("script"));
            if (script.isEmpty()) return 0;
            script = Cfg.expandTilde(script);
            List<String> argv = new ArrayList<>(List.of(script));
            if (m.get("args") instanceof List<?> args) {
                for (Object a : args) argv.add(interp(String.valueOf(a)));
            }
            return exec(argv, cwd);
        }
        return 0;
    }

    private int exec(List<String> argv, String cwd) {
        try {
            ProcessBuilder pb = new ProcessBuilder(argv).redirectErrorStream(true);
            File dir = new File(cwd);
            if (dir.isDirectory()) pb.directory(dir);
            else pb.directory(new File("/"));
            pb.environment().put("AGENT_ROLE", role);
            pb.environment().put("AGENT_SLUG", slug);
            pb.environment().put("AGENT_SESSION", session);
            pb.environment().put("AGENT_CITY", city);
            Process p = pb.start();
            p.getInputStream().readAllBytes();
            return p.waitFor();
        } catch (Exception e) {
            return 1;
        }
    }
}
