package myicsee.core

enum class HomeTheme {
    SYSTEM,
    LIGHT,
    DARK,
    ;

    fun dark(systemDark: Boolean): Boolean =
        when (this) {
            SYSTEM -> systemDark
            LIGHT -> false
            DARK -> true
        }
}

object HomePolicy {
    fun theme(raw: String?): HomeTheme = HomeTheme.entries.firstOrNull { it.name == raw } ?: HomeTheme.SYSTEM

    fun matches(
        query: String,
        name: String?,
        host: String?,
    ): Boolean {
        val q = query.trim()
        return matchesTrimmed(q, name, host)
    }

    private fun matchesTrimmed(
        q: String,
        name: String?,
        host: String?,
    ): Boolean =
        q.isEmpty() || name?.contains(q, ignoreCase = true) == true || host?.contains(q, ignoreCase = true) == true

    fun <T> filter(
        items: List<T>,
        query: String,
        name: (T) -> String?,
        host: (T) -> String?,
    ): List<T> {
        val q = query.trim()
        if (q.isEmpty()) return items
        return items.filter { matchesTrimmed(q, name(it), host(it)) }
    }
}
