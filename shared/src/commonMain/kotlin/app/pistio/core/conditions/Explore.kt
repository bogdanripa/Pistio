package app.pistio.core.conditions

import app.pistio.core.Coordinate
import app.pistio.core.i18n.Speech
import app.pistio.core.map.ResortInfo
import app.pistio.core.map.SkiAreaCatalog
import kotlinx.serialization.Serializable
import kotlin.math.roundToInt

/**
 * Explore: any ski area in the world, offline (the bundled catalog). Sections: Your ski areas (from the Logbook),
 * Nearby (within 150 km), Popular. A search matches names, accents and case ignored.
 */
object Explore {
    data class Row(val area: ResortInfo, val country: String?, val km: Int?, val skiedDays: Int) {
        /** "Romania · 38 km · skied 4 days". */
        fun subtitle(s: Speech): String = listOfNotNull(
            country?.let { countryName(it, s) },
            km?.let { "$it km" },
            skiedDays.takeIf { it > 0 }?.let { if (it == 1) s.t("skied 1 day", "schiat 1 zi") else s.t("skied $it days", "schiat $it zile") },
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
     */
    fun sections(catalog: SkiAreaCatalog, here: Coordinate?, visited: Map<String, Int>, known: List<ResortInfo>,
                 query: String, s: Speech): List<Section> {
        fun row(a: ResortInfo) = Row(a, catalog.country(a.id), here?.let { (catalog.distance(a, it) / 1000).roundToInt() },
            visited[a.id] ?: 0)
        val all = (known + catalog.areas).distinctBy { it.id }
        val q = fold(query.trim())
        if (q.isNotEmpty()) {
            val hits = all.filter { fold(it.name).contains(q) }
                .sortedWith(compareBy({ !fold(it.name).startsWith(q) }, { a -> here?.let { catalog.distance(a, it) } ?: 0.0 }, { it.name }))
                .take(40).map(::row)
            return listOf(Section(s.t("RESULTS", "REZULTATE"), hits))
        }
        val out = ArrayList<Section>()
        val mine = visited.entries.sortedByDescending { it.value }.mapNotNull { (id, _) -> all.firstOrNull { it.id == id } ?: sameAs(id, all) }
            .distinctBy { it.id }.take(8).map(::row)
        if (mine.isNotEmpty()) out += Section(s.t("YOUR SKI AREAS", "ZONELE TALE DE SCHI"), mine)
        val taken = mine.map { it.area.id }.toMutableSet()
        if (here != null) {
            val near = catalog.near(here, 150_000.0).filter { it.id !in taken }.take(8).map(::row)
            if (near.isNotEmpty()) out += Section(s.t("NEARBY", "ÎN APROPIERE"), near)
            taken += near.map { it.area.id }
        }
        val popular = popularNames.mapNotNull { n -> catalog.areas.firstOrNull { it.name == n } }.filter { it.id !in taken }
            .sortedBy { a -> here?.let { catalog.distance(a, it) } ?: 0.0 }.take(10).map(::row)
        if (popular.isNotEmpty()) out += Section(s.t("POPULAR", "POPULARE"), popular)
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

    private val countries = mapOf(
        "RO" to ("Romania" to "România"), "IT" to ("Italy" to "Italia"), "AT" to ("Austria" to "Austria"),
        "CH" to ("Switzerland" to "Elveția"), "FR" to ("France" to "Franța"), "DE" to ("Germany" to "Germania"),
        "BG" to ("Bulgaria" to "Bulgaria"), "SK" to ("Slovakia" to "Slovacia"), "CZ" to ("Czechia" to "Cehia"),
        "PL" to ("Poland" to "Polonia"), "SI" to ("Slovenia" to "Slovenia"), "ES" to ("Spain" to "Spania"),
        "AD" to ("Andorra" to "Andorra"), "NO" to ("Norway" to "Norvegia"), "SE" to ("Sweden" to "Suedia"),
        "FI" to ("Finland" to "Finlanda"), "US" to ("USA" to "SUA"), "CA" to ("Canada" to "Canada"), "JP" to ("Japan" to "Japonia"),
        "GR" to ("Greece" to "Grecia"), "UA" to ("Ukraine" to "Ucraina"), "HU" to ("Hungary" to "Ungaria"),
        "RS" to ("Serbia" to "Serbia"), "BA" to ("Bosnia" to "Bosnia"), "GB" to ("UK" to "Marea Britanie"),
        "CN" to ("China" to "China"), "RU" to ("Russia" to "Rusia"), "TR" to ("Türkiye" to "Turcia"), "NZ" to ("New Zealand" to "Noua Zeelandă"),
        "AU" to ("Australia" to "Australia"), "CL" to ("Chile" to "Chile"), "AR" to ("Argentina" to "Argentina"),
        "KR" to ("South Korea" to "Coreea de Sud"), "HR" to ("Croatia" to "Croația"), "GE" to ("Georgia" to "Georgia"),
    )

    fun countryName(code: String, s: Speech): String = countries[code]?.let { s.t(it.first, it.second) } ?: code
}

/** The notification types people can turn off (GET/PUT /api/notifications). "Need help" isn't one: it always rings. */
@Serializable
data class NotificationPrefs(
    val requests: Boolean = true,
    val friendDays: Boolean = true,
    val messages: Boolean = true,
    val groups: Boolean = true,
    val arrival: Boolean = true,
    val season: Boolean = true,
    val snow: Boolean = true,
    val updates: Boolean = true,
) {
    fun get(key: String): Boolean = when (key) {
        "requests" -> requests; "friendDays" -> friendDays; "messages" -> messages; "groups" -> groups
        "arrival" -> arrival; "season" -> season; "snow" -> snow; "updates" -> updates; else -> true
    }

    fun with(key: String, on: Boolean): NotificationPrefs = when (key) {
        "requests" -> copy(requests = on); "friendDays" -> copy(friendDays = on); "messages" -> copy(messages = on)
        "groups" -> copy(groups = on); "arrival" -> copy(arrival = on); "season" -> copy(season = on)
        "snow" -> copy(snow = on); "updates" -> copy(updates = on); else -> this
    }

    data class Kind(val key: String, val title: String, val detail: String)

    companion object {
        /** The rows of More > Notifications, in order. */
        fun kinds(s: Speech): List<Kind> = listOf(
            Kind("requests", s.t("Friend requests", "Cereri de prietenie"), s.t("Someone wants to be friends", "Cineva vrea să fiți prieteni")),
            Kind("friendDays", s.t("Friends skiing", "Prieteni pe pârtie"), s.t("A friend starts skiing where you are", "Un prieten începe să schieze unde ești")),
            Kind("messages", s.t("Quick messages", "Mesaje rapide"), s.t("“Wait for me”, “You OK?” and the rest", "„Așteaptă-mă”, „Ești bine?” și celelalte")),
            Kind("groups", s.t("Groups", "Grupuri"), s.t("Someone joins or invites you", "Cineva intră sau te invită")),
            Kind("arrival", s.t("Arriving at a ski area", "Sosirea într-o zonă de schi"), s.t("Welcome, and who is already skiing there", "Bun venit, și cine schiază deja acolo")),
            Kind("season", s.t("Season opening", "Deschiderea sezonului"), s.t("Resorts you've skied, once a season", "Stațiunile unde ai schiat, o dată pe sezon")),
            Kind("snow", s.t("Fresh snow", "Zăpadă proaspătă"), s.t("Resorts from the last 30 days, within 250 km", "Stațiuni din ultimele 30 de zile, la cel mult 250 km")),
            Kind("updates", s.t("New app version", "Versiune nouă"), s.t("One notice per new build", "O notificare pentru fiecare versiune nouă")),
        )
    }
}

/** POST /api/arrival's reply: friends skiing at this ski area right now. */
@Serializable
data class ArrivalReply(val skiing: List<ArrivalFriend> = emptyList())

@Serializable
data class ArrivalFriend(val id: String, val name: String, val since: Double? = null) {
    val firstName: String get() = name.trim().substringBefore(' ').ifEmpty { name }
}
