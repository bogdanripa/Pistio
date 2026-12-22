package app.pistio.core.community

import app.pistio.core.activity.QueueLevel
import app.pistio.core.i18n.Speech
import app.pistio.core.routing.Route

/**
 * How live reports and queue times look and read, shared so both apps agree. Colours are ARGB; each report
 * colour carries its own text colour with at least 4.5:1 contrast, so tiles read the same in light and dark mode.
 */
object LiveReportStyle {
    fun reportLabel(c: Contribution, now: Double, sp: Speech): String {
        val label = if (c.kind == ContributionKind.CLOSURE && !c.communityConfirmed(now))
            sp.t("Possible closure", "Posibil închis") else title(c.kind, sp)
        return label + " · " + age(now - c.createdAt, sp)
    }

    fun confidence(c: Contribution, now: Double, sp: Speech): String = when {
        c.wayId == null -> sp.t("Only on this device", "Doar pe acest dispozitiv")
        c.queuedVote != null -> sp.t("Waiting to sync", "În așteptarea sincronizării")
        c.communityConfirmed(now) -> sp.t("Community confirmed", "Confirmat de comunitate")
        else -> sp.t("Community · Unconfirmed", "Comunitate · Neconfirmat")
    }

    /** A new warning can arrive after guidance started. Keep confirmed closures prominent. */
    fun routeWarning(route: Route, reports: List<Contribution>, area: String?, now: Double, sp: Speech): String? {
        val hazards = reports.filter { it.resortId == area && it.visibleReport(now) &&
            it.kind in setOf(ContributionKind.CLOSURE, ContributionKind.ICY, ContributionKind.HAZARD, ContributionKind.ACCIDENT) }
        if (hazards.isEmpty()) return null
        val onRoute = route.steps.mapNotNull { step ->
            val report = hazards.filter { it.wayId == step.wayId }
                .maxByOrNull { it.kind == ContributionKind.CLOSURE && it.communityConfirmed(now) } ?: return@mapNotNull null
            step.title to report
        }
        val (way, report) = onRoute.firstOrNull { it.second.kind == ContributionKind.CLOSURE && it.second.communityConfirmed(now) }
            ?: onRoute.firstOrNull() ?: return null
        return "$way · ${reportLabel(report, now, sp)} · ${confidence(report, now, sp)}"
    }

    fun title(kind: ContributionKind, sp: Speech): String = when (kind) {
        ContributionKind.CROWDING -> sp.t("Crowded", "Aglomerat")
        ContributionKind.LONG_QUEUE -> sp.t("Long queue", "Coadă mare")
        ContributionKind.ACCIDENT -> sp.t("Accident", "Accident")
        ContributionKind.ICY -> sp.t("Icy", "Gheață")
        ContributionKind.CLOSURE -> sp.t("Closed", "Închis")
        ContributionKind.FOG -> sp.t("Fog", "Ceață")
        ContributionKind.GREAT_SNOW -> sp.t("Great snow", "Zăpadă super")
        ContributionKind.HAZARD -> sp.t("Hazard", "Pericol")
        ContributionKind.QUEUE_TIME -> sp.t("Queue time", "Timp la coadă")
        else -> kind.label
    }

    /** The one-line explanation under a tile ("people down", "poor visibility"). */
    fun hint(kind: ContributionKind, sp: Speech): String = when (kind) {
        ContributionKind.CROWDING -> sp.t("Busy slope", "Pârtie plină")
        ContributionKind.LONG_QUEUE -> sp.t("Wait at the lift", "Așteptare la lift")
        ContributionKind.ACCIDENT -> sp.t("Someone down", "Cineva căzut")
        ContributionKind.ICY -> sp.t("Hard, slippery", "Dur, alunecos")
        ContributionKind.CLOSURE -> sp.t("Lift or slope shut", "Lift sau pârtie oprită")
        ContributionKind.FOG -> sp.t("Poor visibility", "Vizibilitate slabă")
        ContributionKind.GREAT_SNOW -> sp.t("Fresh, soft, fun", "Proaspătă, moale")
        ContributionKind.HAZARD -> sp.t("Rocks, holes, gear", "Pietre, gropi, obiecte")
        else -> ""
    }

    fun color(kind: ContributionKind): Long = when (kind) {
        ContributionKind.CROWDING -> 0xFFC2410C
        ContributionKind.LONG_QUEUE -> 0xFF9A3412
        ContributionKind.ACCIDENT -> 0xFFB91C1C
        ContributionKind.ICY -> 0xFF0369A1
        ContributionKind.CLOSURE -> 0xFF1E293B
        ContributionKind.FOG -> 0xFF475569
        ContributionKind.GREAT_SNOW -> 0xFF0045FB
        ContributionKind.HAZARD -> 0xFFFACC15
        else -> 0xFF051840
    }

    fun onColor(kind: ContributionKind): Long = if (kind == ContributionKind.HAZARD) 0xFF051840 else 0xFFFFFFFF

    /** Queue bars and badges: walk-on green through long-wait red. */
    fun queueColor(level: QueueLevel): Long = when (level) {
        QueueLevel.NONE -> 0xFF16A34A
        QueueLevel.SHORT -> 0xFF0891B2
        QueueLevel.MEDIUM -> 0xFFF59E0B
        QueueLevel.LONG -> 0xFFFF4D2E
    }

    /** "8 min", "walk-on". */
    fun wait(seconds: Double, sp: Speech): String =
        if (QueueLevel.of(seconds) == QueueLevel.NONE) sp.t("walk-on", "fără coadă")
        else "${kotlin.math.round(seconds / 60).toInt()} min"

    /** "4 min ago", "just now". */
    fun age(seconds: Double, sp: Speech): String {
        val m = (seconds / 60).toInt()
        return when {
            m < 1 -> sp.t("just now", "acum")
            m < 60 -> sp.t("$m min ago", "acum $m min")
            else -> sp.t("${m / 60} h ago", "acum ${m / 60} h")
        }
    }
}
