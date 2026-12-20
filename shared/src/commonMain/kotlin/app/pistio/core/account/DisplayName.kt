package app.pistio.core.account

/**
 * The name friends see. Sign-in names are sometimes odd (an email, a handle, all caps, "ANA   maria"), so
 * onboarding asks people to confirm it: suggested as "First L." and cleaned the same way on both apps.
 */
object DisplayName {
    const val MIN = 2
    const val MAX = 30

    /** "ANA   maria popescu" -> "Ana Maria Popescu"; trimmed, spaces collapsed, each word capitalised (hyphens too). */
    fun clean(raw: String): String = raw.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.joinToString(" ") { w ->
        w.split('-').joinToString("-") { p -> p.lowercase().replaceFirstChar { it.uppercase() } }
    }.take(MAX).trim()

    /** Null when fine, else why not (the screen says it). */
    fun problem(raw: String): Problem? {
        val n = clean(raw)
        return when {
            n.length < MIN -> Problem.TOO_SHORT
            '@' in n || n.contains("http", ignoreCase = true) || n.contains("www.", ignoreCase = true) -> Problem.NOT_A_NAME
            n.none { it.isLetter() } -> Problem.NOT_A_NAME
            else -> null
        }
    }

    enum class Problem { TOO_SHORT, NOT_A_NAME }

    /** The suggestion from the sign-in name: "Bogdan R." from "Bogdan Ripa"; an email or handle gives nothing. */
    fun suggest(signInName: String?): String {
        val n = clean(signInName ?: return "")
        if (problem(n) != null) return ""
        val parts = n.split(' ')
        return if (parts.size >= 2) "${parts.first()} ${parts.last().first()}." else n
    }
}
