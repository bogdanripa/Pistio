package app.pistio.core.community

import app.pistio.core.i18n.Speech
import app.pistio.core.map.MapWay

/**
 * The words of the slope / lift card (the sheet a tap on the map opens), shared so both apps say the same
 * thing. Layout follows the approved mockup (docs/design-system.md, "Slope card"): dark header with the
 * slope's colour stripe, a live line, TAKE ME TO, "How is it right now?" one-tap tiles, the links at the
 * bottom, and a quiet footer.
 */
object SlopeCard {
    /** Tile order on the card: snow, weather, crowds, then safety (pairs read across a 2-column grid). */
    val reportOrder: List<ContributionKind> = listOf(
        ContributionKind.GREAT_SNOW, ContributionKind.ICY,
        ContributionKind.FOG, ContributionKind.CROWDING,
        ContributionKind.LONG_QUEUE, ContributionKind.CLOSURE,
        ContributionKind.HAZARD, ContributionKind.ACCIDENT,
    )

    /** "RED SLOPE · 2.5 KM": the header's small line above the name. */
    fun kicker(facts: String): String = facts.uppercase()

    /**
     * The line under the name: the newest report on this way ("Icy · 4 min ago", "+2 more"), or, when there
     * is none, an invitation (only if [canReport]: exploring from afar can't report).
     */
    fun liveLine(way: MapWay, reports: List<Contribution>, now: Double, canReport: Boolean, sp: Speech): String {
        val mine = reports.filter { it.wayId == way.id && it.visibleReport(now) }.sortedByDescending { it.createdAt }
        val first = mine.firstOrNull()
            ?: return if (canReport) sp.t("No reports right now. Be the first.", "Nicio raportare acum. Fii primul.")
                else sp.t("No reports right now.", "Nicio raportare acum.")
        val more = mine.size - 1
        return LiveReportStyle.reportLabel(first, now, sp) + if (more > 0) sp.t(" · +$more more", " · încă $more") else ""
    }

    /** Whether the live line shows a report (teal dot) or nothing yet (grey dot). */
    fun hasLive(way: MapWay, reports: List<Contribution>, now: Double): Boolean =
        reports.any { it.wayId == way.id && it.visibleReport(now) }

    fun takeMeTo(sp: Speech) = sp.t("Take me to", "Du-mă la").uppercase()
    fun howIsIt(sp: Speech) = sp.t("How is it right now?", "Cum e acum?").uppercase()
    fun oneTap(sp: Speech) = sp.t("one tap", "o atingere")

    /** After a tap: who sees it. */
    fun thanks(way: MapWay, sp: Speech) = if (way.isLift)
        sp.t("Thanks! Skiers at this lift see your report now.", "Mulțumim! Schiorii de la acest teleferic îți văd raportarea acum.")
        else sp.t("Thanks! Skiers on this slope see your report now.", "Mulțumim! Schiorii de pe această pârtie îți văd raportarea acum.")

    /** Under an end button when there's no route yet (no fix, or not reachable). */
    fun fromTheLifts(sp: Speech) = sp.t("from the lifts", "de la instalații")

    fun nickname(sp: Speech) = sp.t("Nickname it", "Dă-i o poreclă")
    fun fixMap(sp: Speech) = sp.t("Fix the map", "Corectează harta")
    fun problem(sp: Speech) = sp.t("Report a problem", "Raportează o problemă")
    fun close(sp: Speech) = sp.t("Close", "Închide")
}
