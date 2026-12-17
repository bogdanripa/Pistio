package app.pistio.core.social

import kotlinx.serialization.Serializable

/** Who uses a nickname: just me, or everyone in one of my groups. */
@Serializable
enum class AliasScope { PERSONAL, GROUP }

/**
 * A name a skier or a group uses for a lift or slope, e.g. "N1" or "the chair with the yellow bubble"
 * for the same chairlift. Used to understand voice requests ("take me to N1") and in guidance
 * ("Take N1, the Fortini chairlift, on your left").
 */
@Serializable
data class Alias(
    val id: String,
    val resortId: String,
    val wayId: String,
    val phrase: String,
    val scope: AliasScope,
    /** Set when [scope] is GROUP. */
    val groupId: String? = null,
    val ownerId: String,
    val ownerName: String? = null,
    val createdAt: Double,
)

/**
 * The nicknames one skier understands: their own, plus those of the groups they're in.
 * When both exist for the same lift, their own wins.
 */
class AliasBook(all: List<Alias>, val me: String, val groupIds: List<String>) {
    val aliases: List<Alias> = all.filter {
        when (it.scope) {
            AliasScope.PERSONAL -> it.ownerId == me
            AliasScope.GROUP -> it.groupId != null && it.groupId in groupIds
        }
    }

    fun forWay(wayId: String): List<Alias> =
        aliases.filter { it.wayId == wayId }.sortedWith(compareBy({ if (it.scope == AliasScope.PERSONAL) 0 else 1 }, { -it.createdAt }))

    fun preferred(wayId: String): Alias? = forWay(wayId).firstOrNull()

    /**
     * The nickname said somewhere in [text], longest first ("the chair with the yellow bubble" beats
     * "yellow bubble"). Matching ignores case, Romanian diacritics, articles and "n 1" vs "n1".
     */
    fun match(text: String, resortId: String?): Alias? {
        val hay = " ${normalise(text)} "
        return aliases
            .filter { resortId == null || it.resortId == resortId }
            .map { it to normalise(it.phrase) }
            .filter { (_, p) -> p.isNotEmpty() && hay.contains(" $p ") }
            .maxByOrNull { (_, p) -> p.length }
            ?.first
    }

    companion object {
        val empty = AliasBook(emptyList(), "", emptyList())

        private val articles = setOf("the", "a", "an")
        private val diacritics = mapOf('ă' to 'a', 'â' to 'a', 'î' to 'i', 'ș' to 's', 'ş' to 's', 'ț' to 't', 'ţ' to 't')

        fun normalise(s: String): String {
            val words = s.lowercase()
                .map { diacritics[it] ?: it }
                .joinToString("")
                .replace(Regex("[^a-z0-9 ]"), " ")
                .split(' ')
                .filter { it.isNotBlank() && it !in articles }
            // "n 1" → "n1": recognisers split letter-number names.
            val out = mutableListOf<String>()
            for (w in words) {
                val prev = out.lastOrNull()
                if (prev != null && prev.length <= 2 && prev.all { it.isLetter() } && w.all { it.isDigit() }) out[out.size - 1] = prev + w
                else out += w
            }
            return out.joinToString(" ")
        }

        /** "n1" → "N1"; other phrases keep the words as said. */
        fun tidy(phrase: String): String {
            val p = phrase.trim().trimEnd('.', '!', '?').replace(Regex("\\s+"), " ")
            return if (Regex("^[a-zA-Z]{1,3} ?\\d+[a-zA-Z]?$").matches(p)) p.replace(" ", "").uppercase() else p
        }
    }
}
