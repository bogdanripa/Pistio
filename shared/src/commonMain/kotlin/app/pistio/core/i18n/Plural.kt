package app.pistio.core.i18n

/** Which plural form a count takes in each language, by the names Unicode (CLDR) and Android use: one, few, other. */
internal object Plural {
    fun en(n: Int): String = if (n == 1) "one" else "other"

    fun it(n: Int): String = en(n)
    fun de(n: Int): String = en(n)

    /** French says "0 descente", like one. */
    fun fr(n: Int): String = if (n == 0 || n == 1) "one" else "other"

    /** "1 zjazd", "3 zjazdy", "5 zjazdów", "12 zjazdów", "22 zjazdy". */
    fun pl(n: Int): String = when {
        n == 1 -> "one"
        n % 10 in 2..4 && n % 100 !in 12..14 -> "few"
        else -> "other"
    }

    /** "1 minut", "5 minute", "20 de minute", "101 minute". */
    fun ro(n: Int): String = when {
        n == 1 -> "one"
        n == 0 || n % 100 in 1..19 -> "few"
        else -> "other"
    }
}
