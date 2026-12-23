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
        if (ClosedForGood.about(way, reports)?.let { ClosedForGood.applies(it, now) } == true) return sp.texts.closedForGood
        val mine = reports.filter { it.wayId == way.id && it.visibleReport(now) }.sortedByDescending { it.createdAt }
        val first = mine.firstOrNull()
            ?: return if (canReport) sp.texts.noReportsRightNowBe
                else sp.texts.noReportsRightNow
        val more = mine.size - 1
        return LiveReportStyle.reportLabel(first, now, sp) + if (more > 0) sp.texts.more(more) else ""
    }

    /** Whether the live line shows a report (teal dot) or nothing yet (grey dot). */
    fun hasLive(way: MapWay, reports: List<Contribution>, now: Double): Boolean =
        reports.any { it.wayId == way.id && it.visibleReport(now) }

    fun takeMeTo(sp: Speech) = sp.texts.takeMeTo.uppercase()
    fun howIsIt(sp: Speech) = sp.texts.howIsItRightNow.uppercase()
    fun oneTap(sp: Speech) = sp.texts.oneTap

    /**
     * Where my report [c] is now: with the others, or still on this phone. Never says someone sees it before the
     * server has it. [way]: the lift or slope it's about, null for just a spot (those stay on this phone).
     */
    fun sentLine(c: Contribution, way: MapWay?, online: Boolean, sp: Speech): String {
        val what = LiveReportStyle.title(c.kind, sp) + " · "
        return what + when {
            c.wayId == null -> sp.texts.savedOnThisPhoneOnly
            c.queuedVote == null -> if (way?.isLift == true) sp.texts.thanksSkiersAtThisLift
                else sp.texts.thanksSkiersOnThisSlope
            !online -> sp.texts.savedOfflineWellSendIt
            else -> sp.texts.savedOthersSeeItOnce
        }
    }

    fun undo(sp: Speech) = sp.texts.undo
    fun reportAt(sp: Speech) = sp.texts.reportAt.uppercase()
    fun yourSpot(sp: Speech) = sp.texts.yourSpot
    fun notThere(sp: Speech) = sp.texts.somewhereElse

    /** Under an end button when there's no route yet (no fix, or not reachable). */
    fun fromTheLifts(sp: Speech) = sp.texts.fromTheLifts

    fun nickname(sp: Speech) = sp.texts.nicknameIt
    fun fixMap(sp: Speech) = sp.texts.fixTheMap
    fun problem(sp: Speech) = sp.texts.reportAProblem
    fun close(sp: Speech) = sp.texts.close
}
