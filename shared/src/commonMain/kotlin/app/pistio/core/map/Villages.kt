package app.pistio.core.map

import app.pistio.core.Coordinate
import kotlinx.serialization.Serializable
import kotlin.math.abs

/** A town, village or hamlet as the map has it. [main]: it has people of its own counted, so it isn't a quarter of another. */
@Serializable
data class Settlement(val name: String, val at: Coordinate, val main: Boolean = false)

/** Where the slopes and lifts reach a village: [name] of that end of it, and the point to ski to. */
data class VillagePart(val name: String, val at: Coordinate)

/**
 * A village to go to. Some have several parts far from each other (Samnaun: Dorf, Ravaisch, Plan, Laret, Compatsch):
 * people who say "Samnaun" mean any of them, whichever is the fastest to get to ([app.pistio.core.routing.Router.nearestPart]).
 */
data class Village(val name: String, val parts: List<VillagePart>) {
    /** "Samnaun Laret"; just "Samnaun" for the village itself. */
    fun nameOf(part: VillagePart): String =
        if (Villages.words(part.name).let { p -> Villages.words(name).let { p == it || p.startsWith("$it ") } }) part.name else "$name ${part.name}"
}

object Villages {
    /** A lift's bottom or a slope's end this close (m) to a village is where you get to it. */
    internal const val REACH = 900.0
    /** Hamlets up to this far (m) from a village, and about as high (m), are parts of it: Laret of Samnaun, not Alp Trida above. */
    private const val PART_OF = 4_000.0
    private const val SAME_VALLEY = 250.0
    private const val SAME_SPOT = 400.0

    internal fun words(s: String) = Places.fold(s).replace('-', ' ').trim()

    fun of(map: ResortMap): List<Village> {
        val arrivals = map.edges.filter { it.boardsLift }.map { it.from } + map.ways.values.filter { it.type == WayType.PISTE }.mapNotNull { w ->
            w.geometry.lastOrNull()?.let { map.nearestNode(it) }
        }
        val points = arrivals.distinct()
        val heights = runCatching { map.elevation }.getOrNull()
        class Found(val place: Settlement, val part: VillagePart, val height: Double?)
        val found = map.settlements.mapNotNull { p ->
            val node = points.minByOrNull { map.nodes[it].distanceTo(p.at) } ?: return@mapNotNull null
            if (map.nodes[node].distanceTo(p.at) > REACH) null else Found(p, VillagePart(p.name, map.nodes[node]), heights?.height(node))
        }
        // "Courchevel Moriond" and "Courchevel Le Praz" are Courchevel, whichever commune they're in.
        fun named(p: Found) = found.filter { it !== p && words(p.place.name).startsWith(words(it.place.name) + " ") }.maxByOrNull { it.place.name.length }
        val heads = found.filter { p -> p.place.main || found.any { named(it) === p } }
        fun head(p: Found): Found = if (p in heads) p else named(p) ?: heads
            .filter { h -> h.place.main && h.place.at.distanceTo(p.place.at) <= PART_OF && (h.height == null || p.height == null || abs(h.height - p.height) <= SAME_VALLEY) }
            .minByOrNull { it.place.at.distanceTo(p.place.at) } ?: p
        return found.groupBy { head(it) }.map { (h, parts) ->
            // One slope's end between two hamlets is the nearer one's.
            Village(h.place.name, (listOf(h) + (parts - h).sortedBy { it.place.at.distanceTo(it.part.at) }).map { it.part }
                .fold(emptyList()) { kept, x -> if (kept.any { it.at.distanceTo(x.at) < SAME_SPOT }) kept else kept + x })
        }.sortedWith(compareByDescending<Village> { it.parts.size }.thenBy { it.name })
    }

    /** The village [said]: all of it, or one part alone when that's what was named ("Laret"); null when there's none called so. */
    fun find(said: String, map: ResortMap): Village? {
        val q = words(said)
        if (q.isEmpty()) return null
        map.villages.firstOrNull { words(it.name) == q }?.let { return it }
        for (v in map.villages) v.parts.firstOrNull { words(it.name) == q || words(v.nameOf(it)) == q }?.let { return Village(it.name, listOf(it)) }
        // No village is just "Méribel": Méribel-Mottaret and Méribel Village are.
        val several = map.villages.flatMap { it.parts }.filter { words(it.name).startsWith("$q ") }
        return if (several.isEmpty()) null else Village(several.first().name.take(said.trim().length), several)
    }

    /** For the search list: villages, and parts of them, whose name has all the words of [query]. */
    fun search(query: String, map: ResortMap): List<Village> {
        val terms = words(query).split(' ').filter { it.isNotEmpty() }
        if (terms.isEmpty()) return emptyList()
        fun hit(name: String) = words(name).split(' ').let { ws -> terms.all { t -> ws.any { it.startsWith(t) } } }
        return map.villages.flatMap { v -> if (hit(v.name)) listOf(v) else v.parts.filter { hit(v.nameOf(it)) }.map { Village(v.nameOf(it), listOf(it)) } }
    }
}
