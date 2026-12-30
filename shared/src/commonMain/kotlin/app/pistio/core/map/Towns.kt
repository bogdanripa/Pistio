package app.pistio.core.map

import app.pistio.core.Coordinate
import kotlinx.serialization.Serializable

/** A town or village a ski area reaches, named on its map. */
@Serializable
data class Town(val name: String, val at: Coordinate)

/**
 * The towns named on the map of a ski area that goes across several of them (Les Trois Vallées, the Dolomites), so
 * that you know which valley you're looking at. An area with one town stays as it is: its own name says enough.
 * The website's maps have a copy of these rules: tools/resorts/towns.mjs.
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
        CITY("city", 1_500.0, 6), TOWN("town", 1_500.0, 4), VILLAGE("village", 1_500.0, 2), HAMLET("hamlet", 500.0, 0);

        companion object { fun of(tags: Map<String, String>) = entries.firstOrNull { it.osmValue == tags["place"] } }
    }

    fun isTown(tags: Map<String, String>): Boolean = Kind.of(tags) != null

    /**
     * The towns to name out of [places] (OpenStreetMap tags and where) in an area with these lift [stations], the best
     * known first; none when they're all in one spot. A place called like one of the [resorts] around comes first, as
     * that's the name skiers look for: Méribel ("Meribel-les-Allues" on the map, a hamlet) has as many lifts near it as
     * Belvedere, a few houses 900 m away. Then villages and up, then hamlets: Lech, not Oberlech above it, which has
     * more lifts. Among equals, the lifts that start there count.
     */
    fun across(places: List<Pair<Map<String, String>, Coordinate>>, stations: List<Coordinate>, resorts: List<ResortInfo> = emptyList()): List<Town> {
        class Found(val town: Town, val rank: Int, val score: Int, val people: Int, val nearest: Double)
        val spots = stations.distinct() // two sections of a gondola meet in one station
        val found = places.mapNotNull { (tags, at) ->
            val kind = Kind.of(tags) ?: return@mapNotNull null
            val name = nameOf(tags) ?: return@mapNotNull null
            val metres = spots.map { it.distanceTo(at) }
            val own = metres.count { it <= OWN_STATIONS }
            if (metres.none { it <= kind.reach } || kind == Kind.HAMLET && own < SKI_HAMLET) return@mapNotNull null
            // A mapped population usually means a municipality, not one of its quarters.
            val resort = resorts.any { isNamedAfter(it, name, at) }
            Found(Town(name, at), if (resort) 2 else if (kind != Kind.HAMLET) 1 else 0, kind.weight + own + if ("population" in tags) 2 else 0,
                tags["population"]?.filter { it.isDigit() }?.toIntOrNull() ?: 0, metres.min())
        }.sortedWith(compareByDescending<Found> { it.rank }.thenByDescending { it.score }.thenByDescending { it.people }.thenBy { it.nearest }.thenBy { it.town.name }).map { it.town }.distinctBy { Places.fold(it.name) }
            .fold(emptyList<Town>()) { kept, t -> if (kept.any { it.at.distanceTo(t.at) < SAME_PLACE }) kept else kept + t }
        val apart = found.any { a -> found.any { b -> a.at.distanceTo(b.at) >= SPREAD } }
        return if (apart) asSkiersCallThem(found, resorts) else emptyList()
    }

    private fun words(s: String) = Places.fold(s).replace('-', ' ').trim()

    /** "Méribel", "Méribel-Mottaret" and "Méribel Village" in the ski area Méribel. */
    private fun isNamedAfter(resort: ResortInfo, town: String, at: Coordinate): Boolean {
        val r = words(resort.name)
        return r.isNotEmpty() && resort.box.contains(at) && (words(town) + " ").startsWith("$r ")
    }

    /** Where no town has a ski area's own name, the best known one called after it gets it: "Meribel-les-Allues" is Méribel. */
    private fun asSkiersCallThem(towns: List<Town>, resorts: List<ResortInfo>): List<Town> {
        val out = towns.toMutableList()
        for (r in resorts) {
            if (out.any { words(it.name) == words(r.name) }) continue
            val i = out.indexOfFirst { isNamedAfter(r, it.name, it.at) }
            if (i >= 0) out[i] = out[i].copy(name = r.name)
        }
        return out
    }

    /**
     * The name as written there. Where that's several languages in one ("Urtijëi - Ortisei - St. Ulrich") or a script
     * the skier may not read, the international one; in the Dolomites, else the Italian one (Ortisei).
     */
    internal fun nameOf(tags: Map<String, String>): String? {
        val name = tags["name"]?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val several = name.split(" - ", " / ", " – ")
        val foreign = name.any { it.isLetter() && it.code >= 0x370 && it.code !in 0x1E00..0x1EFF }
        if (several.size == 1 && !foreign) return name
        val international = (tags["name:en"] ?: tags["int_name"] ?: tags["name:it"].takeIf { several.size > 1 })?.trim()?.takeIf { it.isNotEmpty() && " - " !in it && " / " !in it }
        return international ?: several.first().trim()
    }
}
