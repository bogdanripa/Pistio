package app.pistio.core.voice

import app.pistio.core.i18n.Lang

/**
 * A sentence the way Pistio's own voice (Supertonic 3) wants to read it. Follows the text steps of the `supertonic`
 * Python package (MIT, Supertone Inc.), so the phone says what the samples said.
 */
object VoiceText {
    private val replacements = listOf(
        "\u2013" to "-", "\u2011" to "-", "\u2014" to "-", "\u00af" to " ", "_" to " ",
        "\u201c" to "\"", "\u201d" to "\"", "\u201e" to "\"", "\u2018" to "'", "\u2019" to "'", "\u00b4" to "'", "`" to "'",
        "[" to " ", "]" to " ", "|" to " ", "/" to " ", "#" to " ", "→" to " ", "←" to " ", "@" to " at ",
    )
    private val decoration = Regex("[♥☆♡©\\\\]")
    private val spaceBefore = Regex(" ([,.!?;:'])")
    private val doubledQuotes = Regex("([\"'])\\1+")
    private val spaces = Regex("\\s+")
    private const val ENDINGS = ".!?;:,'\")]}…。」』】〉》›»"

    /** [nfkd]: the sentence with its accents taken apart (Unicode NFKD), which each phone does itself. */
    fun prepare(nfkd: String, lang: Lang): String {
        var t = nfkd
        for ((from, to) in replacements) t = t.replace(from, to)
        t = t.replace(decoration, "")
            .replace(spaceBefore, "$1")
            .replace(doubledQuotes, "$1")
            .replace(spaces, " ").trim()
        if (t.isEmpty() || t.last() !in ENDINGS) t += "."
        return "<${lang.tag}>$t</${lang.tag}>"
    }

    /** The voice's number for each letter. [table]: by UTF-16 code, -1 for letters it doesn't know, which are left out. */
    fun ids(prepared: String, table: IntArray): LongArray =
        prepared.mapNotNull { c -> table.getOrNull(c.code)?.takeIf { it >= 0 }?.toLong() }.toLongArray()
}
