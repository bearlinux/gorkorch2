package gork;

public final class Naming {
    // role names MUST NOT contain '_'; slug unrestricted; parse on FIRST '_'.
    public static String normalizeSlug(String role, String slug) {
        String pre = role + "_";
        return slug.startsWith(pre) ? slug.substring(pre.length()) : slug;
    }

    public static String sessionName(String role, String slug) { return role + "_" + slug; }

    public static String[] parseSession(String s) {
        int i = s.indexOf('_');
        if (i < 0) return new String[]{s, ""};
        return new String[]{s.substring(0, i), s.substring(i + 1)};
    }
}
