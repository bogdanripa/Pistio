package app.pistio.core.map

import app.pistio.core.Coordinate
import app.pistio.core.social.AliasBook
import kotlinx.serialization.Serializable

/**
 * What locals and regulars call things, seeded per resort: areas ("Spinale", "Grostè"), lifts by
 * number ("32"), mishearings ("5 lague"). Points at an official lift or slope number, which is what
 * the printed piste map uses, so it survives OSM edits.
 */
@Serializable
data class SeedName(
    val name: String,
    /** Other ways people say it, or speech recognisers hear it. */
    val spoken: List<String> = emptyList(),
    /** Official number of the lift or slope it points at. */
    val ref: String,
    val type: WayType,
    /** "Go to Spinale" means the top of the Spinale lift; "take the 32" means its bottom. */
    val toTop: Boolean = true,
    /** An area: labelled on the map in capitals. */
    val isArea: Boolean = true,
)

/** A seeded name resolved against the map. */
@Serializable
data class Place(
    val id: String,
    val name: String,
    val spoken: List<String>,
    val wayId: String,
    val destination: Coordinate,
    val toTop: Boolean,
    val isArea: Boolean,
)

object Places {
    /** Resolves seeds by ref and type; a ref split over several OSM ways uses the run's first or last piece. */
    fun resolve(seeds: List<SeedName>, ways: Collection<MapWay>): List<Place> = seeds.mapNotNull { seed ->
        val parts = ways.filter { it.type == seed.type && it.ref.equals(seed.ref, ignoreCase = true) && it.geometry.size >= 2 }
        if (parts.isEmpty()) return@mapNotNull null
        val starts = parts.map { it.geometry.first() }
        val ends = parts.map { it.geometry.last() }
        // The head piece starts where no other piece ends; the tail ends where no other piece starts.
        val head = parts.firstOrNull { p -> ends.none { it.distanceTo(p.geometry.first()) < 5 } } ?: parts.first()
        val tail = parts.firstOrNull { p -> starts.none { it.distanceTo(p.geometry.last()) < 5 } } ?: parts.last()
        val way = if (seed.toTop && seed.type == WayType.LIFT) tail else head
        val dest = if (seed.toTop && seed.type == WayType.LIFT) way.geometry.last() else way.geometry.first()
        Place("seed-${seed.type.name.lowercase()}-${seed.ref}-${AliasBook.normalise(seed.name).replace(' ', '-')}",
            seed.name, seed.spoken, way.id, dest, seed.toTop, seed.isArea)
    }

    /**
     * The place a phrase means: exact name or spoken form inside the text first (longest wins), then a
     * close spelling ("marileva", "groste", "spinal"). Text should already have numbers as digits.
     */
    fun match(text: String, places: List<Place>): Place? {
        val hay = " ${fold(text)} "
        val exact = places.flatMap { p -> (listOf(p.name) + p.spoken).map { p to fold(it) } }
            .filter { (_, phrase) -> phrase.isNotEmpty() && hay.contains(" $phrase ") }
            .maxByOrNull { (_, phrase) -> phrase.length }
        if (exact != null) return exact.first
        val words = fold(text).split(' ').filter { it.isNotEmpty() }
        return places.flatMap { p -> (listOf(p.name) + p.spoken).map { p to fold(it) } }
            .mapNotNull { (p, phrase) ->
                val n = phrase.split(' ').size
                if (phrase.length < 5 || words.size < n) return@mapNotNull null
                val best = (0..words.size - n).minOf { i -> Fuzzy.distance(words.subList(i, i + n).joinToString(" "), phrase) }
                if (best <= phrase.length / 5) Triple(p, best, phrase.length) else null
            }
            .minWithOrNull(compareBy<Triple<Place, Int, Int>> { it.second }.thenByDescending { it.third })
            ?.first
    }

    /** Lower case, no accents (Grostè → groste), no articles, "n 1" → "n1". */
    fun fold(s: String): String = AliasBook.normalise(Fuzzy.stripAccents(s))
}

/** Tolerant spelling comparison for names heard by speech recognition. */
object Fuzzy {
    private val accents = mapOf(
        'à' to 'a', 'á' to 'a', 'â' to 'a', 'ä' to 'a', 'ă' to 'a', 'è' to 'e', 'é' to 'e', 'ê' to 'e', 'ë' to 'e',
        'ì' to 'i', 'í' to 'i', 'î' to 'i', 'ï' to 'i', 'ò' to 'o', 'ó' to 'o', 'ô' to 'o', 'ö' to 'o',
        'ù' to 'u', 'ú' to 'u', 'û' to 'u', 'ü' to 'u', 'ș' to 's', 'ş' to 's', 'ț' to 't', 'ţ' to 't', 'ß' to 's',
    )

    fun stripAccents(s: String): String = s.lowercase().map { accents[it] ?: it }.joinToString("")

    /** Levenshtein distance. */
    fun distance(a: String, b: String): Int {
        if (a == b) return 0
        var prev = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            val cur = IntArray(b.length + 1)
            cur[0] = i
            for (j in 1..b.length) {
                cur[j] = minOf(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
            }
            prev = cur
        }
        return prev[b.length]
    }

    /** Close enough to be the same name: one slip per five letters, nothing for very short words. */
    fun close(heard: String, name: String): Boolean {
        val a = stripAccents(heard)
        val b = stripAccents(name)
        return b.length >= 5 && distance(a, b) <= b.length / 5
    }
}
