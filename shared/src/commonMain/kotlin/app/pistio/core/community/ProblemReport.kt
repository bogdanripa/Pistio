package app.pistio.core.community

import app.pistio.core.Coordinate
import app.pistio.core.i18n.Speech
import kotlinx.serialization.Serializable
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

/**
 * "Report a problem": the safety valve for community content. Anything people add (names, reports,
 * hut facts, nicknames shared with a group) can be wrong, outdated or abusive, and the app itself can
 * misbehave. Reports wait on the phone until the server has them ([ProblemOutbox]); offensive content is hidden
 * for the reporter at once.
 */
@Serializable
enum class ProblemKind {
    MAP_WRONG, DANGER, HUT_INFO, BAD_REPORT, OFFENSIVE, APP_BUG, OTHER;

    fun label(sp: Speech): String = when (this) {
        MAP_WRONG -> sp.texts.theMapIsWrongHere
        DANGER -> sp.texts.somethingDangerous
        HUT_INFO -> sp.texts.hutOrToiletInfoIs
        BAD_REPORT -> sp.texts.aReportOrNameFrom
        OFFENSIVE -> sp.texts.offensiveOrSpam
        APP_BUG -> sp.texts.theAppIsntWorkingRight
        OTHER -> sp.texts.somethingElse
    }

    fun hint(sp: Speech): String = when (this) {
        MAP_WRONG -> sp.texts.aSlopeOrLiftIs
        DANGER -> sp.texts.forEmergenciesCall112Or
        HUT_INFO -> sp.texts.closedForGoodWrongName
        BAD_REPORT -> sp.texts.aClosureQueueOrName
        OFFENSIVE -> sp.texts.wellHideItForYou
        APP_BUG -> sp.texts.whatHappenedAndWhatYou
        OTHER -> ""
    }
}

@Serializable
data class ProblemReport(
    val id: String,
    val kind: ProblemKind,
    val text: String,
    val authorId: String,
    val createdAt: Double,
    val resortId: String? = null,
    val wayId: String? = null,
    val poiId: String? = null,
    /** A community contribution being reported. */
    val contributionId: String? = null,
    val coordinate: Coordinate? = null,
    /** "android 0.1.0", "ios 0.1.0": helps with app bugs. */
    val client: String? = null,
    /** A missing slope or lift as the skier's track drew it. */
    val line: List<Coordinate>? = null,
    /** A restaurant, bar or toilets the map doesn't have, at [coordinate]. */
    val place: MissingPlace? = null,
    /** Says that [contributionId] no longer stands. */
    val takenBack: Boolean = false,
) {
    companion object {
        @OptIn(ExperimentalUuidApi::class)
        fun create(kind: ProblemKind, text: String, authorId: String, now: Double, resortId: String? = null, wayId: String? = null,
                   poiId: String? = null, contributionId: String? = null, coordinate: Coordinate? = null, client: String? = null) =
            ProblemReport(Uuid.random().toString(), kind, text.trim(), authorId, now, resortId, wayId, poiId, contributionId, coordinate, client)

        /**
         * A map correction (name, number, colour, landmark, toilets) for the team to read, or null for a live report,
         * or "closed for good", which reach everyone by themselves (see WayReports).
         */
        fun correction(c: Contribution, client: String, map: app.pistio.core.map.ResortMap? = null): ProblemReport? =
            if (c.kind.isTemporary || c.kind.isShared) null
            else if (c.kind.isMine) create(ProblemKind.MAP_WRONG, MapFixes.teamText(c, map), c.authorId, c.createdAt, c.resortId, c.wayId, null,
                c.id, c.coordinate, client).copy(line = MapFixes.missing(c)?.line?.ifEmpty { null }, place = MapPlaces.place(c))
            else create(ProblemKind.MAP_WRONG, "${c.kind.label(app.pistio.core.i18n.Speech.EN)}: ${c.value}", c.authorId, c.createdAt, c.resortId, c.wayId, c.poiId,
                c.id, c.coordinate, client)

        /** The team already has [c], and I took it back. */
        fun takenBack(c: Contribution, client: String, now: Double): ProblemReport =
            create(ProblemKind.MAP_WRONG, "Taken back: " + MapFixes.teamText(c), c.authorId, now, c.resortId, c.wayId, null, c.id, null, client).copy(takenBack = true)

        /** Kinds that make sense for a slope or lift, a hut, or the app in general. */
        val forWay = listOf(ProblemKind.MAP_WRONG, ProblemKind.DANGER, ProblemKind.BAD_REPORT, ProblemKind.OFFENSIVE, ProblemKind.OTHER)
        val forPoi = listOf(ProblemKind.HUT_INFO, ProblemKind.MAP_WRONG, ProblemKind.BAD_REPORT, ProblemKind.OFFENSIVE, ProblemKind.OTHER)
        val general = ProblemKind.entries.toList()
    }
}
