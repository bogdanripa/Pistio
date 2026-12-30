package app.pistio.core.conditions

import app.pistio.core.Coordinate
import app.pistio.core.i18n.Speech
import app.pistio.core.map.ResortInfo
import app.pistio.core.map.SkiAreaCatalog
import kotlinx.serialization.Serializable
import kotlin.math.roundToInt

/**
 * Explore: any ski area in the world, offline (the bundled catalog). Sections: Your ski areas (from the Logbook),
 * Nearby (within 150 km), Popular. A search matches names and the villages next to an area, accents
 * and case ignored.
 */
object Explore {
    data class Row(val area: ResortInfo, val country: String?, val km: Int?, val skiedDays: Int, val village: String? = null) {
        /** "Romania · 38 km · skied 4 days"; found by a village: "Itter · Austria · 38 km". */
        fun subtitle(s: Speech): String = listOfNotNull(
            village,
            country?.let { countryName(it, s) },
            km?.let { "$it km" },
            skiedDays.takeIf { it > 0 }?.let { if (it == 1) s.texts.skied1Day else s.texts.skiedDays(it) },
        ).joinToString(" · ")
    }

    data class Section(val title: String, val rows: List<Row>)

    /** Well-known ski areas, as the catalog names them. */
    val popularNames = listOf(
        "Livigno", "Zermatt - Breuil-Cervinia", "St. Anton/St. Christoph/Stuben", "Val Thorens - Orelle", "Sölden",
        "Val Gardena", "Dolomiti Superski", "Courchevel", "Tignes - Val d'Isère", "Laax", "SkiWelt Wilder Kaiser - Brixental",
        "Obertauern", "Kronplatz - Plan de Corones", "Cortina d'Ampezzo", "Bansko", "Poiana Brașov", "Sinaia",
        "Whistler Blackcomb", "Vail", "Niseko United",
    )

    /** Fold accents and case: "Brașov" matches "brasov". */
    fun fold(s: String): String = buildString {
        for (ch in s.lowercase()) append(
            when (ch) {
                'ă', 'â', 'à', 'á', 'ä', 'ã', 'å' -> 'a'
                'î', 'ì', 'í', 'ï' -> 'i'
                'ș', 'ş', 'š', 'ś' -> 's'
                'ț', 'ţ' -> 't'
                'è', 'é', 'ê', 'ë' -> 'e'
                'ò', 'ó', 'ô', 'ö', 'õ', 'ø' -> 'o'
                'ù', 'ú', 'û', 'ü' -> 'u'
                'ç', 'č', 'ć' -> 'c'
                'ž', 'ź', 'ż' -> 'z'
                'ñ', 'ń' -> 'n'
                'ý', 'ÿ' -> 'y'
                'ł' -> 'l'
                'ř' -> 'r'
                else -> ch
            },
        )
    }

    /**
     * The Explore list. [visited]: Logbook days per area id; [known]: presets and downloaded areas (for names of
     * areas the catalog lacks). With a [query], one "Results" section, nearest first.
     *
     * A ski area is listed once, however many ids it has: as a preset if it is one (what the phone opens there, with its
     * saved map and ski days), else as the catalog's entry (its live status, weather and events go by that id).
     */
    fun sections(catalog: SkiAreaCatalog, here: Coordinate?, visited: Map<String, Int>, known: List<ResortInfo>,
                 query: String, s: Speech): List<Section> {
        val presets = known.mapNotNull { k -> ResortInfo.presetsInCatalog[k.id]?.let { it to k } }.toMap()
        fun shown(a: ResortInfo): ResortInfo = catalog.entryOf(a)?.let { presets[it.id] ?: it } ?: a
        val every = (known + catalog.areas).distinctBy { it.id }
        val all = every.map(::shown).distinctBy { it.id }
        val days = HashMap<String, Int>()
        for ((id, n) in visited) (every.firstOrNull { it.id == id } ?: sameAs(id, every))?.let { a -> shown(a).id.let { days[it] = (days[it] ?: 0) + n } }
        fun row(a: ResortInfo, village: String? = null) = Row(a, catalog.entryOf(a)?.let { catalog.country(it.id) }, here?.let { (catalog.distance(a, it) / 1000).roundToInt() },
            days[a.id] ?: 0, village)
        val q = fold(query.trim())
        if (q.isNotEmpty()) {
            // By any of its names: Madonna di Campiglio is "Campiglio Dolomiti di Brenta" in the catalog.
            val named = every.filter { fold(it.name).contains(q) }.map(::shown).distinctBy { it.id }
            val names = named.map { it.id }.toSet()
            // And by the villages next to it: nobody in Itter looks for "SkiWelt Wilder Kaiser - Brixental".
            val near = if (q.length < 3) emptyList() else catalog.areas.mapNotNull { a -> catalog.village(a.id, q)?.let { shown(a) to it } }
                .distinctBy { it.first.id }.filter { it.first.id !in names }
            // A village that's exactly what was typed comes before names that only have it somewhere inside.
            val hits = (named.map { Triple(it, null, if (fold(it.name).startsWith(q)) 0 else 2) } +
                near.map { (a, v) -> Triple(a, v, if (fold(v) == q) 1 else 3) })
                .sortedWith(compareBy({ it.third }, { (a) -> here?.let { catalog.distance(a, it) } ?: 0.0 }, { it.first.name }))
                .take(40).map { (a, v) -> row(a, v) }
            return listOf(Section(s.texts.results, hits))
        }
        val out = ArrayList<Section>()
        val mine = days.entries.sortedByDescending { it.value }.mapNotNull { (id, _) -> all.firstOrNull { it.id == id } }.take(8).map(::row)
        if (mine.isNotEmpty()) out += Section(s.texts.yourSkiAreas, mine)
        val taken = mine.map { it.area.id }.toMutableSet()
        if (here != null) {
            val near = catalog.near(here, 150_000.0).map(::shown).distinctBy { it.id }.filter { it.id !in taken }.take(8).map(::row)
            if (near.isNotEmpty()) out += Section(s.texts.nearby, near)
            taken += near.map { it.area.id }
        }
        val popular = popularNames.mapNotNull { n -> catalog.areas.firstOrNull { it.name == n } }.map(::shown).distinctBy { it.id }.filter { it.id !in taken }
            .sortedBy { a -> here?.let { catalog.distance(a, it) } ?: 0.0 }.take(10).map(::row)
        if (popular.isNotEmpty()) out += Section(s.texts.popular, popular)
        return out
    }

    /** A Logbook day tagged with an area this phone opened ("area-4535-2551"): the catalog area at that spot. */
    private fun sameAs(id: String, all: List<ResortInfo>): ResortInfo? {
        val p = Regex("^area-(-?\\d+)-(-?\\d+)$").find(id)?.groupValues ?: return null
        val c = Coordinate(p[1].toDouble() / 100, p[2].toDouble() / 100)
        return all.firstOrNull { it.box.contains(c) }
    }

    /** Logbook days per area: what "Your ski areas" lists. */
    fun visitedCounts(resortIds: List<String?>): Map<String, Int> = resortIds.filterNotNull().groupingBy { it }.eachCount()

    fun countryName(code: String, s: Speech): String = when (code) {
        "RO" -> s.texts.romania
        "IT" -> s.texts.italy
        "AT" -> s.texts.austria
        "CH" -> s.texts.switzerland
        "FR" -> s.texts.france
        "DE" -> s.texts.germany
        "BG" -> s.texts.bulgaria
        "SK" -> s.texts.slovakia
        "CZ" -> s.texts.czechia
        "PL" -> s.texts.poland
        "SI" -> s.texts.slovenia
        "ES" -> s.texts.spain
        "AD" -> s.texts.andorra
        "NO" -> s.texts.norway
        "SE" -> s.texts.sweden
        "FI" -> s.texts.finland
        "US" -> s.texts.usa
        "CA" -> s.texts.canada
        "JP" -> s.texts.japan
        "GR" -> s.texts.greece
        "UA" -> s.texts.ukraine
        "HU" -> s.texts.hungary
        "RS" -> s.texts.serbia
        "BA" -> s.texts.bosnia
        "GB" -> s.texts.uk
        "CN" -> s.texts.china
        "RU" -> s.texts.russia
        "TR" -> s.texts.tRkiye
        "NZ" -> s.texts.aNewZealand
        "AU" -> s.texts.australia
        "CL" -> s.texts.chile
        "AR" -> s.texts.argentina
        "KR" -> s.texts.southKorea
        "HR" -> s.texts.croatia
        "GE" -> s.texts.georgia
        else -> code
    }
}
