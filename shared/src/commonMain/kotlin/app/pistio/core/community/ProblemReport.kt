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
        MAP_WRONG -> sp.t("The map is wrong here", "Harta e greșită aici")
        DANGER -> sp.t("Something dangerous", "Ceva periculos")
        HUT_INFO -> sp.t("Hut or toilet info is wrong", "Info greșite despre cabană sau toaletă")
        BAD_REPORT -> sp.t("A report or name from others is wrong", "Un raport sau nume de la alții e greșit")
        OFFENSIVE -> sp.t("Offensive or spam", "Ofensator sau spam")
        APP_BUG -> sp.t("The app isn't working right", "Aplicația nu merge cum trebuie")
        OTHER -> sp.t("Something else", "Altceva")
    }

    fun hint(sp: Speech): String = when (this) {
        MAP_WRONG -> sp.t("A slope or lift is missing, in the wrong place, or wrongly connected.", "O pârtie sau instalație lipsește, e greșit plasată sau legată.")
        DANGER -> sp.t("For emergencies call 112 or the ski patrol first.", "Pentru urgențe sună întâi la 112 sau la salvamont.")
        HUT_INFO -> sp.t("Closed for good, wrong name, toilets not where we say.", "Închisă definitiv, nume greșit, toaletele nu sunt unde spunem.")
        BAD_REPORT -> sp.t("A closure, queue or name someone added that isn't true.", "O închidere, coadă sau nume adăugat de cineva care nu e adevărat.")
        OFFENSIVE -> sp.t("We'll hide it for you now and review it.", "Îl ascundem pentru tine acum și îl verificăm.")
        APP_BUG -> sp.t("What happened, and what you expected.", "Ce s-a întâmplat și ce te așteptai.")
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
) {
    companion object {
        @OptIn(ExperimentalUuidApi::class)
        fun create(kind: ProblemKind, text: String, authorId: String, now: Double, resortId: String? = null, wayId: String? = null,
                   poiId: String? = null, contributionId: String? = null, coordinate: Coordinate? = null, client: String? = null) =
            ProblemReport(Uuid.random().toString(), kind, text.trim(), authorId, now, resortId, wayId, poiId, contributionId, coordinate, client)

        /**
         * A map correction (name, number, colour, landmark, toilets) for the team to read, or null for a live report,
         * which everyone at the ski area sees by itself (see WayReports).
         */
        fun correction(c: Contribution, client: String): ProblemReport? =
            if (c.kind.isTemporary) null
            else create(ProblemKind.MAP_WRONG, "${c.kind.label}: ${c.value}", c.authorId, c.createdAt, c.resortId, c.wayId, c.poiId,
                c.id, c.coordinate, client)

        /** Kinds that make sense for a slope or lift, a hut, or the app in general. */
        val forWay = listOf(ProblemKind.MAP_WRONG, ProblemKind.DANGER, ProblemKind.BAD_REPORT, ProblemKind.OFFENSIVE, ProblemKind.OTHER)
        val forPoi = listOf(ProblemKind.HUT_INFO, ProblemKind.MAP_WRONG, ProblemKind.BAD_REPORT, ProblemKind.OFFENSIVE, ProblemKind.OTHER)
        val general = ProblemKind.entries.toList()
    }
}
