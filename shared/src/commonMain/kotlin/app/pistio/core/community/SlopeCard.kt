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

    /**
     * Where my report [c] is now: with the others, or still on this phone. Never says someone sees it before the
     * server has it. [way]: the lift or slope it's about, null for just a spot (those stay on this phone).
     */
    fun sentLine(c: Contribution, way: MapWay?, online: Boolean, sp: Speech): String {
        val what = LiveReportStyle.title(c.kind, sp) + " · "
        return what + when {
            c.wayId == null -> sp.t("Saved on this phone only: no lift or slope here on the map.",
                "Salvat doar pe telefon: aici nu e niciun lift sau pârtie pe hartă.")
            c.queuedVote == null -> if (way?.isLift == true) sp.t("Thanks! Skiers at this lift see it now.", "Mulțumim! Schiorii de la acest lift o văd acum.")
                else sp.t("Thanks! Skiers on this slope see it now.", "Mulțumim! Schiorii de pe această pârtie o văd acum.")
            !online -> sp.t("Saved offline. We'll send it when you have signal.", "Salvat offline. O trimitem când ai semnal.")
            else -> sp.t("Saved. Others see it once it's sent.", "Salvat. Ceilalți o văd după ce se trimite.")
        }
    }

    fun undo(sp: Speech) = sp.t("Undo", "Anulează")
    fun reportAt(sp: Speech) = sp.t("Report at", "Raportează la").uppercase()
    fun yourSpot(sp: Speech) = sp.t("Your spot", "Locul tău")
    fun notThere(sp: Speech) = sp.t("Somewhere else?", "Altundeva?")

    /** Under an end button when there's no route yet (no fix, or not reachable). */
    fun fromTheLifts(sp: Speech) = sp.t("from the lifts", "de la instalații")

    fun nickname(sp: Speech) = sp.t("Nickname it", "Dă-i o poreclă")
    fun fixMap(sp: Speech) = sp.t("Fix the map", "Corectează harta")
    fun problem(sp: Speech) = sp.t("Report a problem", "Raportează o problemă")
    fun close(sp: Speech) = sp.t("Close", "Închide")
}
