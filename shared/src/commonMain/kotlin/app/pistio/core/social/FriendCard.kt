package app.pistio.core.social

import app.pistio.core.activity.ActivityKind
import app.pistio.core.i18n.Lang
import app.pistio.core.i18n.Speech
import app.pistio.core.routing.Route
import app.pistio.core.routing.RouteAdvice
import kotlinx.serialization.Serializable
import kotlin.math.max
import kotlin.math.roundToInt

/** `blocked` in the server's replies (server/moderation.js). */
@Serializable
data class BlockedPeople(val blocked: List<RequestPerson>? = null)

/** [FriendCard.bond]. */
enum class Bond { FRIENDS, NOT_YET, ASKED, THEY_ASKED }

/** A big number with its small unit: "1.1" "KM". */
data class CardNumber(val value: String, val unit: String)

/**
 * The words of the friend card (the sheet a tap on a friend opens), shared so both apps say the same thing. Layout
 * follows the approved mockup (docs/design-system.md, "Friend card"): dark header with who, how far, where and
 * battery; the conversation; one-tap tiles and "Write your own"; GET TOGETHER; and a quiet "Report or block".
 */
object FriendCard {
    /** Messages shown before "Earlier messages". */
    const val SHOWN = 5

    // The header.

    /** "Live · 1 min ago" / "Last seen 25 min ago". */
    fun kicker(updatedAt: Double, now: Double, stale: Boolean, sp: Speech): String {
        val ago = FriendLive.ago(max(0.0, now - updatedAt), sp)
        return if (stale) sp.t("Last seen $ago", "Văzut ultima dată $ago") else "Live · $ago"
    }
    fun paused(sp: Speech) = sp.t("Location paused", "Locație pe pauză")
    fun notSharing(sp: Speech) = sp.t("Not sharing location right now", "Nu își partajează locația acum")

    /**
     * Nothing live to show. A friend isn't sharing; someone I only share a group with may well be, but I see group
     * members' positions in group mode only, so the card says where I know them from instead.
     */
    fun nothingLive(id: String, graph: SocialGraph, now: Double, sp: Speech): String =
        if (graph.isFriend(id)) notSharing(sp)
        else graph.activeGroups(now).firstOrNull { id in it.memberIds }?.let { sp.t("In ${it.name}", "În ${it.name}") } ?: notSharing(sp)

    fun distance(m: Double, sp: Speech): CardNumber = when {
        m >= 9_950 -> CardNumber((m / 1000).roundToInt().toString(), "KM")
        m >= 950 -> CardNumber(((m / 100).roundToInt() / 10.0).toString().removeSuffix(".0").let { if (sp.lang == Lang.RO) it.replace('.', ',') else it }, "KM")
        else -> CardNumber((max(1, (m / 10).roundToInt()) * 10).toString(), "M")
    }
    fun away(sp: Speech) = sp.t("away", "distanță")

    /** The slope or lift they're on, or what they're doing. */
    fun place(way: String?, activity: ActivityKind, sp: Speech): String = placeWords(way, activity, sp).uppercase()

    /** The same, not in capitals: "Red 77", "On a lift". */
    fun placeWords(way: String?, activity: ActivityKind, sp: Speech): String = way?.takeIf { it.isNotBlank() } ?: when (activity) {
        ActivityKind.SKIING -> sp.t("Skiing", "Schiază")
        ActivityKind.LIFT -> sp.t("On a lift", "Pe teleschi")
        else -> sp.t("Stopped", "Pe loc")
    }

    /** Under [place]: "skiing now", "on the lift", "stopped here"; an old position says so. */
    fun placeLabel(way: String?, activity: ActivityKind, stale: Boolean, sp: Speech): String = when {
        stale -> sp.t("last seen", "ultima dată")
        way.isNullOrBlank() -> sp.t("right now", "chiar acum")
        activity == ActivityKind.SKIING -> sp.t("skiing now", "schiază acum")
        activity == ActivityKind.LIFT -> sp.t("on the lift", "pe instalație")
        else -> sp.t("stopped here", "stă aici")
    }

    /** For screen readers: "Battery 64%". */
    fun batteryName(sp: Speech) = sp.t("Battery", "Baterie")

    /** Under the battery: "battery", or its age when the reading is old. */
    fun batteryLabel(updatedAt: Double, now: Double, sp: Speech): String =
        if (BatteryGauge.isStale(updatedAt, now)) FriendLive.ago(now - updatedAt, sp) else sp.t("battery", "baterie")

    // Someone from a group who isn't my friend (yet).

    /** Where the two of us stand: a request I sent, one they sent, or neither. */
    fun bond(id: String, graph: SocialGraph, requests: FriendRequests): Bond = when {
        graph.isFriend(id) -> Bond.FRIENDS
        requests.incoming.any { it.from?.id == id } -> Bond.THEY_ASKED
        requests.outgoing.any { it.to?.id == id } -> Bond.ASKED
        else -> Bond.NOT_YET
    }
    fun addFriend(sp: Speech) = sp.t("Add friend", "Adaugă prieten")
    fun requestSent(sp: Speech) = sp.t("Request sent", "Cerere trimisă")
    fun acceptRequest(sp: Speech) = sp.t("Accept friend request", "Acceptă cererea de prietenie")

    // The conversation.

    fun earlier(sp: Speech) = sp.t("Earlier messages", "Mesaje mai vechi")
    fun writeYourOwn(sp: Speech) = sp.t("Write your own", "Scrie tu ceva")
    /** In the empty box: "Message Matei". */
    fun placeholder(name: String, sp: Speech) = FriendsSkiing.firstName(name).let { sp.t("Message $it", "Mesaj pentru $it") }
    fun send(sp: Speech) = sp.t("Send", "Trimite")

    /** Before the first typed message (the stores ask for it): the rules, agreed once per phone. */
    fun rulesTitle(sp: Speech) = sp.t("Keep it friendly", "Hai să fim prietenoși")
    fun rulesText(sp: Speech) = sp.t(
        "By writing messages you agree to Pistio's Terms of use: no insults, threats or hate. If someone reports you, the Pistio team reads what you wrote to them and can stop your messages.",
        "Scriind mesaje, ești de acord cu Termenii Pistio: fără jigniri, amenințări sau ură. Dacă te raportează cineva, echipa Pistio citește ce i-ai scris și îți poate opri mesajele.")
    fun rulesAgree(sp: Speech) = sp.t("Agree", "De acord")
    fun rulesRead(sp: Speech) = sp.t("Read the Terms", "Citește Termenii")
    fun cancel(sp: Speech) = sp.t("Cancel", "Anulează")

    // Get together.

    fun getTogether(sp: Speech) = sp.t("Get together", "Vedeți-vă").uppercase()
    fun takeMeThere(sp: Speech) = sp.t("Take me there", "Du-mă acolo")
    /** Under it: "≈ 9 min · 1 lift". */
    fun wayLine(route: Route, sp: Speech): String {
        val n = RouteAdvice.lifts(route)
        return RouteAdvice.about(route.duration) + when (n) { 0 -> ""; 1 -> " · 1 lift"; else -> sp.t(" · $n lifts", " · $n lifturi") }
    }
    fun showOnMap(sp: Speech) = sp.t("Show on map", "Arată pe hartă")

    // Report or block.

    fun reportOrBlock(sp: Speech) = sp.t("Report or block", "Raportează sau blochează")
    fun report(sp: Speech) = sp.t("Report messages", "Raportează mesajele")
    fun block(name: String, sp: Speech) = FriendsSkiing.firstName(name).let { sp.t("Block $it", "Blochează pe $it") }
    fun blockText(sp: Speech) = sp.t(
        "Blocking ends the friendship. Neither of you can see or message the other, even in a group. We don't tell them.",
        "Dacă blochezi, nu mai sunteți prieteni. Nu vă mai vedeți și nu vă mai puteți scrie, nici într-un grup. Nu îi spunem.")
    fun reportText(sp: Speech) = sp.t("Reporting sends us the last messages they typed to you.",
        "Dacă raportezi, primim ultimele mesaje pe care ți le-a scris.")
    fun reported(sp: Speech) = sp.t("Reported. Thanks, we'll read it.", "Raportat. Mulțumim, citim ce a scris.")
    fun blockedTitle(sp: Speech) = sp.t("Blocked", "Blocați")
    fun unblock(sp: Speech) = sp.t("Unblock", "Deblochează")
    fun unblockNote(sp: Speech) = sp.t("Unblocking doesn't make you friends again: send a request or an invite.",
        "Deblocarea nu vă face din nou prieteni: trimite o cerere sau o invitație.")
    fun offline(sp: Speech) = sp.t("Couldn't reach Pistio. Try again when you have signal.", "Nu am putut ajunge la Pistio. Încearcă din nou când ai semnal.")

    /** Is there something typed by [fromId], to me or in a group, that could be reported? */
    fun canReport(messages: List<QuickMessage>, fromId: String): Boolean = messages.any { it.isTyped && it.fromId == fromId }
}
