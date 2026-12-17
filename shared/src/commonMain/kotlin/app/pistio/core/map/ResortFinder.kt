package app.pistio.core.map

import app.pistio.core.BoundingBox
import app.pistio.core.Coordinate
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Which ski area am I at? No picker: known areas first (pilot presets and ones already downloaded),
 * then OpenStreetMap — ski areas are mapped as `landuse=winter_sports` with a name and a boundary.
 */
/** "Nearest ski area: Sinaia, about 120 km": shown when you're not at one. */
data class NearestArea(val name: String, val distance: Double) {
    /** "Nearest ski area: Sinaia, about 120 km away." */
    fun label(s: app.pistio.core.i18n.Speech): String {
        val km = (distance / 1000).let { if (it >= 20) (it / 5).roundToInt() * 5 else max(1, it.roundToInt()) }
        return s.t("Nearest ski area: $name, about $km km away.", "Cea mai apropiată zonă de schi: $name, la aproximativ $km km.")
    }
}

object ResortFinder {
    /** Within this of a known area's box counts as being there. */
    const val MARGIN = 1_500.0
    /** Search radius for unknown ski areas. */
    const val RADIUS = 4_000

    /** A known ski area I'm in (or at the edge of), nearest first. */
    fun known(c: Coordinate, areas: List<ResortInfo>): ResortInfo? =
        areas.filter { it.box.expanded(MARGIN).contains(c) }.minByOrNull { it.box.center.distanceTo(c) }

    /** Overpass: named ski areas around me (with bounds) and how many slopes/lifts are close. */
    fun query(c: Coordinate): String {
        val at = "around:$RADIUS,${c.latitude},${c.longitude}"
        return """
            [out:json][timeout:25];
            nwr["landuse"="winter_sports"]($at);
            out tags bb;
            (way["piste:type"="downhill"]($at);way["aerialway"]($at););
            out count;
        """.trimIndent()
    }

    /** How far to look for "the nearest ski area" when you're not at one (m). */
    const val NEAREST_RADIUS = 150_000

    /** Overpass: named ski areas within [NEAREST_RADIUS], with their bounds (for "nearest ski area: …"). */
    fun nearestQuery(c: Coordinate): String {
        val at = "around:$NEAREST_RADIUS,${c.latitude},${c.longitude}"
        return """
            [out:json][timeout:25];
            (way["landuse"="winter_sports"]["name"]($at);relation["landuse"="winter_sports"]["name"]($at););
            out tags bb qt;
        """.trimIndent()
    }

    /**
     * The nearest real ski area (not a sledging hill: its area spans at least 700 m) from [nearestQuery]'s
     * answer and the areas Pistio already knows, with the distance to its middle. Null if none is in range.
     */
    fun nearest(json: String?, c: Coordinate, known: List<ResortInfo> = emptyList()): NearestArea? {
        val found = mutableListOf<NearestArea>()
        val elements = json?.let { runCatching { Json.parseToJsonElement(it).jsonObject["elements"]!!.jsonArray }.getOrNull() }.orEmpty()
        for (e in elements) {
            val o = e.jsonObject
            val name = (o["tags"] as? JsonObject)?.get("name")?.jsonPrimitive?.contentOrNull ?: continue
            val b = o["bounds"] as? JsonObject ?: continue
            fun d(k: String) = b[k]?.jsonPrimitive?.doubleOrNull
            val box = BoundingBox(d("minlat") ?: continue, d("minlon") ?: continue, d("maxlat") ?: continue, d("maxlon") ?: continue)
            if (Coordinate(box.minLatitude, box.minLongitude).distanceTo(Coordinate(box.maxLatitude, box.maxLongitude)) < 700) continue
            found += NearestArea(name, box.center.distanceTo(c))
        }
        known.filter { it.id != "area-" && !it.id.startsWith("area-") }.forEach { found += NearestArea(it.name, it.box.center.distanceTo(c)) }
        return found.filter { it.distance <= NEAREST_RADIUS * 1.2 }.minByOrNull { it.distance }
    }

    /**
     * The ski area for [c] from [query]'s answer, or null if there's no skiing here (fewer than
     * [minWays] slopes and lifts). Named areas give the name and box; several polygons of one area
     * (common: one per sector) are merged by name.
     */
    fun parse(json: String, c: Coordinate, minWays: Int = 8): ResortInfo? {
        val elements = runCatching { Json.parseToJsonElement(json).jsonObject["elements"]!!.jsonArray }.getOrNull() ?: return null
        var count = 0
        val areas = mutableListOf<Pair<String, BoundingBox>>()
        for (e in elements) {
            val o = e.jsonObject
            val tags = o["tags"] as? JsonObject
            if (o["type"]?.jsonPrimitive?.contentOrNull == "count") {
                count = tags?.get("total")?.jsonPrimitive?.contentOrNull?.toIntOrNull()
                    ?: tags?.get("ways")?.jsonPrimitive?.contentOrNull?.toIntOrNull() ?: 0
                continue
            }
            val name = tags?.get("name")?.jsonPrimitive?.contentOrNull ?: continue
            val b = o["bounds"] as? JsonObject ?: continue
            fun d(k: String) = b[k]?.jsonPrimitive?.doubleOrNull
            val box = BoundingBox(d("minlat") ?: continue, d("minlon") ?: continue, d("maxlat") ?: continue, d("maxlon") ?: continue)
            areas += name to box
        }
        if (count < minWays) return null
        val byName = areas.groupBy({ it.first }, { it.second }).mapValues { (_, boxes) -> boxes.reduce { a, b -> a.union(b) } }
        // The named area I'm in, else the biggest one nearby.
        val best = byName.entries.filter { it.value.expanded(MARGIN).contains(c) }.maxByOrNull { it.value.areaDegrees }
            ?: byName.entries.maxByOrNull { it.value.areaDegrees }
        if (best == null) return ResortInfo.around(c)
        // Generous box: lifts and slopes often stick out of the landuse polygon.
        val box = best.value.expanded(max(1_000.0, MARGIN))
        return ResortInfo("osm-" + slug(best.key) + "-" + (box.center.latitude * 100).roundToInt() + "-" + (box.center.longitude * 100).roundToInt(),
            best.key, box)
    }

    private fun slug(s: String) = s.lowercase().map { if (it.isLetterOrDigit()) it else '-' }.joinToString("").trim('-').take(40)

    private val BoundingBox.areaDegrees: Double get() = (maxLatitude - minLatitude) * (maxLongitude - minLongitude)

    private fun BoundingBox.union(o: BoundingBox) = BoundingBox(minOf(minLatitude, o.minLatitude), minOf(minLongitude, o.minLongitude),
        maxOf(maxLatitude, o.maxLatitude), maxOf(maxLongitude, o.maxLongitude))
}
