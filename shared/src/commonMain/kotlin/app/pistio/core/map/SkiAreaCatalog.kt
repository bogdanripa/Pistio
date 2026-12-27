package app.pistio.core.map

import app.pistio.core.BoundingBox
import app.pistio.core.Coordinate

/**
 * Every operating downhill ski area in the world (OpenSkiMap / OpenStreetMap), about 4,300, from a small TSV
 * (`shared/catalog/skiareas.tsv`) that the phone downloads and keeps ([SkiAreaList]). It lets the phone recognise a ski
 * area offline, the first time you're there, without having opened it in Pistio: the arrival reminder works anywhere.
 */
class SkiAreaCatalog(val areas: List<ResortInfo>, private val countries: Map<String, String> = emptyMap()) {
    /** The ISO country code of a catalog area ("RO"), if known. */
    fun country(id: String): String? = countries[id]

    companion object {
        /** Lifts and slopes often stick out of the ski area's outline: boxes are widened by this (m). */
        const val PAD = 1_000.0

        val EMPTY = SkiAreaCatalog(emptyList())

        /** Lines of `id, name, country, minLat, minLon, maxLat, maxLon`, tab-separated, after a header. */
        fun parse(tsv: String): SkiAreaCatalog {
            val countries = HashMap<String, String>()
            val areas = tsv.lineSequence().drop(1).mapNotNull { line ->
                val f = line.split('\t')
                if (f.size < 7) return@mapNotNull null
                val box = BoundingBox(f[3].toDoubleOrNull() ?: return@mapNotNull null, f[4].toDoubleOrNull() ?: return@mapNotNull null,
                    f[5].toDoubleOrNull() ?: return@mapNotNull null, f[6].toDoubleOrNull() ?: return@mapNotNull null)
                if (f[2].isNotEmpty()) countries["ska-" + f[0]] = f[2]
                ResortInfo("ska-" + f[0], f[1], box.expanded(PAD))
            }.toList()
            return SkiAreaCatalog(areas, countries)
        }
    }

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

