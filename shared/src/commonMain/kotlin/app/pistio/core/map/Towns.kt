package app.pistio.core.map

import app.pistio.core.Coordinate
import kotlinx.serialization.Serializable

/** A town or village a ski area reaches, named on its map. */
@Serializable
data class Town(val name: String, val at: Coordinate)

/**
 * The towns named on the map of a ski area that goes across several of them (Les Trois Vallées, the Dolomites), so
 * that you know which valley you're looking at. An area with one town stays as it is: its own name says enough.
 */
object Towns {
    /** An area goes across several towns when two of them are at least this far apart (m). server/maps.js knows it too. */
    const val SPREAD = 3_000.0
    /** Lift stations this close (m) are a town's own: the more it has, the more skiers know it. */
    private const val OWN_STATIONS = 1_200.0
    /** A hamlet is named only as a ski village (Val Thorens is one): with this many stations. Alpine valleys are full of others. */
    private const val SKI_HAMLET = 3
    /** A place this close (m) to a better known one is part of it. */
    private const val SAME_PLACE = 1_500.0

    /** What OpenStreetMap says of a place: how far from a lift it still counts as part of the area (m), and its head start. */
    private enum class Kind(val osmValue: String, val reach: Double, val weight: Int) {
        CITY("city", 1_500.0, 6), TOWN("town", 1_500.0, 4), VILLAGE("village", 1_000.0, 2), HAMLET("hamlet", 500.0, 0);

        companion object { fun of(tags: Map<String, String>) = entries.firstOrNull { it.osmValue == tags["place"] } }
    }

    fun isTown(tags: Map<String, String>): Boolean = Kind.of(tags) != null

    /**
     * The towns to name out of [places] (OpenStreetMap tags and where) in an area with these lift [stations], the best
     * known first; none when they're all in one spot. Ski villages are often mapped as hamlets, so the lifts that start
     * there count for more than the kind of place.
     */
    fun across(places: List<Pair<Map<String, String>, Coordinate>>, stations: List<Coordinate>): List<Town> {
        class Found(val town: Town, val score: Int)
        val found = places.mapNotNull { (tags, at) ->
            val kind = Kind.of(tags) ?: return@mapNotNull null
            val name = nameOf(tags) ?: return@mapNotNull null
            val metres = stations.map { it.distanceTo(at) }
            val own = metres.count { it <= OWN_STATIONS }
            if (metres.none { it <= kind.reach } || kind == Kind.HAMLET && own < SKI_HAMLET) return@mapNotNull null
            // A mapped population usually means a municipality, not one of its quarters.
            Found(Town(name, at), kind.weight + own + if ("population" in tags) 2 else 0)
        }.sortedWith(compareByDescending<Found> { it.score }.thenBy { it.town.name }).map { it.town }.distinctBy { Places.fold(it.name) }
            .fold(emptyList<Town>()) { kept, t -> if (kept.any { it.at.distanceTo(t.at) < SAME_PLACE }) kept else kept + t }
        val apart = found.any { a -> found.any { b -> a.at.distanceTo(b.at) >= SPREAD } }
        return if (apart) found else emptyList()
    }

    /**
     * The name as written there. Where that's several languages in one ("Urtijëi - Ortisei - St. Ulrich") or a script
     * the skier may not read, the international one.
     */
    private fun nameOf(tags: Map<String, String>): String? {
        val name = tags["name"]?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val several = name.split(" - ", " / ", " – ")
        val foreign = name.any { it.isLetter() && it.code >= 0x370 && it.code !in 0x1E00..0x1EFF }
        if (several.size == 1 && !foreign) return name
        val international = (tags["name:en"] ?: tags["int_name"])?.trim()?.takeIf { it.isNotEmpty() && " - " !in it && " / " !in it }
        return international ?: several.first().trim()
    }
}
