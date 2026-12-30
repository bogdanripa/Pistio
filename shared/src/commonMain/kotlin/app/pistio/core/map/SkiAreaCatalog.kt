package app.pistio.core.map

import app.pistio.core.BoundingBox
import app.pistio.core.Coordinate
import app.pistio.core.conditions.Explore

/**
 * Every operating downhill ski area in the world (OpenSkiMap / OpenStreetMap), about 4,300, from a small TSV
 * (`shared/catalog/skiareas.tsv`) that the phone downloads and keeps ([SkiAreaList]). It lets the phone recognise a ski
 * area offline, the first time you're there, without having opened it in Pistio: the arrival reminder works anywhere.
 */
class SkiAreaCatalog(val areas: List<ResortInfo>, private val countries: Map<String, String> = emptyMap(),
                     private val villages: Map<String, String> = emptyMap()) {
    /** The ISO country code of a catalog area ("RO"), if known. */
    fun country(id: String): String? = countries[id]

    /** Every area's villages as they're searched, "|soll|itter", folded once: a search runs at every letter typed. */
    private val villagesFolded by lazy { villages.mapValues { Explore.fold("|" + it.value) } }

    /** The village next to a catalog area ([id]) that somebody typing [folded] means: one of its words starts with it. */
    fun village(id: String, folded: String): String? {
        val text = villagesFolded[id] ?: return null
        if (WORD_STARTS.none { text.contains(it + folded) }) return null
        return villages.getValue(id).split('|').map { it to Explore.fold(it) }
            .filter { (_, f) -> f.startsWith(folded) || WORD_STARTS.any { f.contains(it + folded) } }
            .minByOrNull { (_, f) -> if (f == folded) 0 else if (f.startsWith(folded)) 1 else 2 }?.first
    }

    private val byId by lazy { areas.associateBy { it.id } }
    private val byName by lazy { areas.groupBy { Places.fold(it.name) } }

    /**
     * Areas the catalog has twice (the export does: Štrbské Pleso, Martinské hole), by the id of the one to leave out,
     * with the one to show: the same name, and the bigger one's map has all of the smaller one. Two hills of one town, or
     * two halves of one ski area, stay apart.
     */
    private val doubles: Map<String, ResortInfo> by lazy {
        val out = HashMap<String, ResortInfo>()
        for (same in byName.values) {
            if (same.size < 2) continue
            val kept = ArrayList<ResortInfo>()
            for (a in same.sortedByDescending { it.box.areaDegrees }) {
                val whole = kept.firstOrNull { it.box.contains(a.box.expanded(-PAD)) }
                if (whole != null) out[a.id] = whole else kept += a
            }
        }
        out
    }

    /**
     * The catalog's entry for [a], wherever [a] comes from: a preset's, a double's, or the one an area found on
     * OpenStreetMap ("osm-sinaia-4536-2551") is. Null when the catalog doesn't have it.
     */
    fun entryOf(a: ResortInfo): ResortInfo? {
        val e = byId[ResortInfo.presetsInCatalog[a.id] ?: a.id]
            ?: byName[Places.fold(a.name)]?.firstOrNull { it.box.contains(a.box.center) && a.box.contains(it.box.center) }
            ?: return null
        return doubles[e.id] ?: e
    }

    companion object {
        /** Lifts and slopes often stick out of the ski area's outline: boxes are widened by this (m). */
        const val PAD = 1_000.0

        private val WORD_STARTS = listOf("|", " ", "-")

        val EMPTY = SkiAreaCatalog(emptyList())

        /** Lines of `id, name, country, minLat, minLon, maxLat, maxLon, villages`, tab-separated, after a header. */
        fun parse(tsv: String): SkiAreaCatalog {
            val countries = HashMap<String, String>()
            val villages = HashMap<String, String>()
            val areas = tsv.lineSequence().drop(1).mapNotNull { line ->
                val f = line.split('\t')
                if (f.size < 7) return@mapNotNull null
                val box = BoundingBox(f[3].toDoubleOrNull() ?: return@mapNotNull null, f[4].toDoubleOrNull() ?: return@mapNotNull null,
                    f[5].toDoubleOrNull() ?: return@mapNotNull null, f[6].toDoubleOrNull() ?: return@mapNotNull null)
                if (f[2].isNotEmpty()) countries["ska-" + f[0]] = f[2]
                f.getOrNull(7)?.takeIf { it.isNotEmpty() }?.let { villages["ska-" + f[0]] = it }
                ResortInfo("ska-" + f[0], f[1], box.expanded(PAD))
            }.toList()
            return SkiAreaCatalog(areas, countries, villages)
        }
    }

    private val BoundingBox.areaDegrees: Double get() = (maxLatitude - minLatitude) * (maxLongitude - minLongitude)

    private fun BoundingBox.contains(o: BoundingBox) =
        contains(Coordinate(o.minLatitude, o.minLongitude)) && contains(Coordinate(o.maxLatitude, o.maxLongitude))

    /** Ski areas whose box is within [radius] metres of [c], nearest first. */
    fun near(c: Coordinate, radius: Double): List<ResortInfo> {
        // Cheap pre-filter in degrees (a degree of latitude is ~111 km) before measuring.
        val dLat = radius / 111_000.0 + 0.5
        return areas.asSequence()
            .filter { it.box.center.latitude in (c.latitude - dLat)..(c.latitude + dLat) }
            .map { it to distance(it, c) }
            .filter { it.second <= radius }
            .sortedBy { it.second }
            .map { it.first }
            .toList()
    }

    /** The [n] nearest ski areas to [c], whatever the distance. */
    fun nearest(c: Coordinate, n: Int): List<ResortInfo> = areas.sortedBy { distance(it, c) }.take(n)

    /** Metres from [c] to [r]'s box (0 inside). */
    fun distance(r: ResortInfo, c: Coordinate): Double {
        val b = r.box
        return c.distanceTo(Coordinate(c.latitude.coerceIn(b.minLatitude, b.maxLatitude), c.longitude.coerceIn(b.minLongitude, b.maxLongitude)))
    }

    /** [known] areas (presets, downloaded) first, then the catalog's within [radius] of [c] that aren't the same place. */
    fun around(c: Coordinate, known: List<ResortInfo>, radius: Double): List<ResortInfo> {
        val extra = near(c, radius).filter { a -> known.none { k -> k.box.contains(a.box.center) || a.box.contains(k.box.center) } }
        return known + extra
    }
}

