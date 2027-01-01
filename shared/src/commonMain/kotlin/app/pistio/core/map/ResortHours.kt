package app.pistio.core.map

/**
 * Ski areas' own hours, from their sites, and those of lifts that differ. Each one carries its dates, so a schedule
 * stops being used by itself when its season ends. Hours are for getting on: "last ride up" where the resort gives it.
 *
 * To add a resort: its map id(s), hours in OpenStreetMap's notation, and where they come from.
 */
internal object ResortHours {
    class Area(val hours: OpeningHours?, /** By the lift's name on the map ([Places.fold]). */ val lifts: Map<String, OpeningHours?>)

    /** For schedules published without dates: this winter only. */
    private const val WINTER = "2026 Nov 15-2027 Apr 30"
    private val byId = HashMap<String, Area>()

    private fun area(vararg ids: String, hours: String, lifts: Map<String, String> = emptyMap()) {
        val a = Area(OpeningHours.parse(hours), lifts.entries.associate { Places.fold(it.key) to OpeningHours.parse(it.value) })
        ids.forEach { byId[it] = a }
    }

    init {
        // campigliodolomiti.it, "By cable cars", read 2026-12-23.
        area("madonna-di-campiglio", "ska-fd830ae87b", hours = "$WINTER 08:30-16:30")
        // mayrhofen.at, "Prices and opening hours winter", read 2026-12-23.
        val valley = "2026 Dec 04-2026 Dec 24 08:30-17:00; 2026 Dec 25-2027 Apr 11 08:00-16:30"
        val moesl = "2026 Dec 12-2026 Dec 24 08:30-17:00; 2026 Dec 25-2027 Apr 04 08:00-16:00"
        area("ska-0e7ba1fd10", "osm-mayrhofen-hippach-4716-1179",
            hours = "2026 Dec 04-2026 Dec 24 08:30-16:00; 2026 Dec 25-2027 Apr 11 08:00-16:00",
            lifts = mapOf("Penkenbahn" to valley, "Horbergbahn" to valley, "Möslbahn I" to moesl, "Möslbahn II" to moesl,
                "Ahornbahn" to "2026 Dec 12-2027 Apr 04 07:30-16:30"))
        // sinaiago.ro (the day's notice of 2026-12-22): town lifts 8 to 17, the upper ones until 16:30.
        val town = "$WINTER 08:00-17:00"
        area("ska-249b71bbd0", "osm-sinaia-4536-2551", hours = "$WINTER 08:30-16:30",
            lifts = mapOf("Telegondola Sinaia" to town, "Telecabina Sinaia - Cota 1400" to town))
        // discoverpoiana.ro, "Instalații", read 2026-12-23.
        area("poiana-brasov", "ska-e057dafbfd", hours = "$WINTER 09:00-16:00",
            lifts = mapOf("Ruia" to "$WINTER 09:00-15:45", "Lupului (I)" to "$WINTER 08:30-15:30",
                "Postăvarul Expres" to "$WINTER 09:00-16:00; $WINTER Fr,Sa 09:00-16:15"))
        // valea-prahovei.com quoting the operator, 2026-11-28.
        area("ska-752b2fef10", hours = "$WINTER 09:00-16:00")
        // skipasslivigno.com, "Lifts and slopes", read 2026-12-23: most lifts; some open at 8 or 9 and close at 17.
        area("ska-4c87ad2b81", hours = "2026 Nov 28-2027 May 02 08:30-16:30")
        // les3vallees.com, "Slopes and skilifts", read 2026-12-23: what most lifts of each valley do.
        area("ska-68b126bc31", "ska-23365b5cea", "ska-e13d9d82f7", hours = "2026 Dec 05-2027 Apr 18 09:00-16:30")
        // serrechevalier-pass.com, timetable 2026-2027, read 2027-01-01: what most lifts do. Each lift's own are in live-status.
        area("ska-94cb050e1e", hours = "2026 Dec 05-2027 Jan 29 09:00-16:15; 2027 Jan 30-2027 Mar 26 09:00-16:45; 2027 Mar 27-2027 Apr 18 09:00-16:30")
        area("ska-3ab7375c47", "ska-b66cd0bd82", hours = "2026 Nov 21-2027 May 02 09:15-16:30")
    }

    fun of(areaId: String): Area? = byId[areaId]
}
