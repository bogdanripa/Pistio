package app.pistio.core.community

import app.pistio.core.activity.QueueLevel
import app.pistio.core.i18n.Speech

/**
 * How live reports and queue times look and read, shared so both apps agree. Colours are ARGB; each report
 * colour carries its own text colour with at least 4.5:1 contrast, so tiles read the same in light and dark mode.
 */
object LiveReportStyle {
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
