package gork

object Naming {
    // role names MUST NOT contain '_'; slug unrestricted; parse on FIRST '_'.
    fun normalizeSlug(role: String, slug: String): String =
        if (slug.startsWith("${role}_")) slug.substring(role.length + 1) else slug

    fun sessionName(role: String, slug: String): String = "${role}_$slug"

    fun parseSession(s: String): Pair<String, String> {
        val i = s.indexOf('_')
        return if (i < 0) s to "" else s.substring(0, i) to s.substring(i + 1)
    }
}
