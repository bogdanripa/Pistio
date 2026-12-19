package app.pistio.core.social

import app.pistio.core.activity.ActivityKind
import app.pistio.core.i18n.Lang
import kotlinx.serialization.Serializable

/**
 * Friend requests (server/friendrequests.js): "Bogdan wants to be your friend" → Accept / Decline on the
 * other phone. Invite links and shaking phones still make friends at once; a request is for someone you
 * skied near, or whose sign-in email you know, when you can't hand them a link.
 */
@Serializable
data class RequestPerson(val id: String, val name: String, val picture: String? = null)

/** One request waiting for an answer: incoming ones have [from], outgoing ones [to]. */
@Serializable
data class FriendRequest(
    val id: String,
    val from: RequestPerson? = null,
    val to: RequestPerson? = null,
    val createdAt: Double = 0.0,
) {
    /** The other person, whichever way it goes. */
    val other: RequestPerson? get() = from ?: to
}

/** The requests part of GET /api/social (and of every friend-request reply). */
@Serializable
data class FriendRequests(
    val incoming: List<FriendRequest> = emptyList(),
    val outgoing: List<FriendRequest> = emptyList(),
    /** Requests I sent that were accepted and I haven't seen in the app yet ("Sergiu accepted your friend request"). */
    val accepted: List<FriendRequest> = emptyList(),
    /** Friends who started skiing near me that I wasn't pushed about (server/daystart.js), shown on open. */
    val skiing: List<FriendSkiing> = emptyList(),
) {
    val isEmpty: Boolean get() = incoming.isEmpty() && outgoing.isEmpty()

    fun withoutAccepted(id: String) = copy(accepted = accepted.filter { it.id != id })

    fun withoutIncoming(id: String) = copy(incoming = incoming.filter { it.id != id })
    fun withoutOutgoing(id: String) = copy(outgoing = outgoing.filter { it.id != id })
    fun withOutgoing(r: FriendRequest) = copy(outgoing = outgoing.filter { it.id != r.id && it.to?.id != r.to?.id } + r)
}

/** "Filip started skiing at Madonna di Campiglio": one friend's start (GET /api/social `skiing`). */
@Serializable
data class FriendSkiing(val id: String, val friendId: String, val name: String, val areaName: String? = null, val at: Double = 0.0)

/**
 * Friends starting their ski day. The server pushes it (batched, at most 3 a day, silent while I ski); the
 * ones it couldn't push show in the app when it opens, under the same not-mid-run rule as requests.
 */
object FriendDayStart {
    /** The starts to show now, together, oldest first: none mid-run, none already seen. */
    fun toShow(requests: FriendRequests, seen: Set<String>, recording: Boolean, paused: Boolean, activity: ActivityKind?): List<FriendSkiing> =
        if (!FriendRequestPrompt.canInterrupt(recording, paused, activity)) emptyList()
        else requests.skiing.filter { it.id !in seen }.sortedBy { it.at }

    private fun names(list: List<String>, lang: Lang): String =
        if (list.size == 1) list[0] else list.dropLast(1).joinToString(", ") + (if (lang == Lang.RO) " și " else " and ") + list.last()

    /** Same words as the push: "Filip started skiing at X" / "Filip and Daniel are skiing at X". */
    fun title(starts: List<FriendSkiing>, lang: Lang): String {
        val who = names(starts.map { it.name }.distinct(), lang)
        val area = starts.firstNotNullOfOrNull { it.areaName }
        val ro = lang == Lang.RO
        val at = area?.let { if (ro) " la $it" else " at $it" } ?: ""
        return if (starts.map { it.name }.distinct().size == 1) (if (ro) "$who a început ziua de schi$at" else "$who started skiing$at")
        else (if (ro) "$who schiază$at" else "$who are skiing$at")
    }

    fun message(lang: Lang) = if (lang == Lang.RO) "Vezi unde sunt pe hartă." else "See where they are on the map."

    fun settingTitle(lang: Lang) = if (lang == Lang.RO) "Când prietenii încep ziua de schi" else "When friends start skiing"
    fun settingDetail(lang: Lang) = if (lang == Lang.RO) "O notificare când un prieten din aceeași zonă începe ziua. Fără sunet cât schiezi."
        else "A notification when a friend at the same ski area starts their day. Silent while you ski."
}

/** Someone from "people you skied near" (GET /api/friend-requests/people). */
@Serializable
data class NearbyPerson(val id: String, val name: String, val picture: String? = null, val requested: Boolean = false)

@Serializable
data class NearbyPeople(val people: List<NearbyPerson> = emptyList())

/** POST /api/friend-requests: status is sent, no_match, already_friends or accepted (they had asked me too). */
@Serializable
data class SendRequestReply(
    val status: String,
    val request: FriendRequest? = null,
    val friend: RequestPerson? = null,
)

/**
 * When to show "Bogdan wants to be your friend". Not chatty while skiing: while a day is recording the
 * prompt waits for a stop (or a pause); otherwise it shows when the app opens. Each request is asked
 * about once per time the app comes to the front ("Later" brings it back next time).
 */
object FriendRequestPrompt {
    /** Whether the prompt may interrupt now. [activity] is what the recorder sees (null: not known yet). */
    fun canInterrupt(recording: Boolean, paused: Boolean, activity: ActivityKind?): Boolean =
        !recording || paused || activity == ActivityKind.STOPPED

    /** The request to ask about now, oldest first, skipping ones already put off since the app came to the front. */
    fun next(requests: FriendRequests, putOff: Set<String>, recording: Boolean, paused: Boolean, activity: ActivityKind?): FriendRequest? =
        if (!canInterrupt(recording, paused, activity)) null
        else requests.incoming.sortedBy { it.createdAt }.firstOrNull { it.id !in putOff && it.from != null }

    /**
     * "Sergiu accepted your friend request", shown in the app once (the push may not have arrived), under the
     * same rule: not mid-run, and after any request waiting for my answer.
     */
    fun nextAccepted(requests: FriendRequests, recording: Boolean, paused: Boolean, activity: ActivityKind?): FriendRequest? =
        if (!canInterrupt(recording, paused, activity)) null else requests.accepted.sortedBy { it.createdAt }.firstOrNull { it.to != null }

    fun acceptedTitle(name: String, lang: Lang) =
        if (lang == Lang.RO) "$name a acceptat cererea ta de prietenie" else "$name accepted your friend request"

    fun acceptedMessage(lang: Lang) = if (lang == Lang.RO) "Acum sunteți prieteni pe Pistio. Vă vedeți pe hartă când sunteți în aceeași zonă de schi."
        else "You're friends on Pistio now: you'll see each other on the map when you're at the same ski area."

    fun title(name: String, lang: Lang) = if (lang == Lang.RO) "$name vrea să fie prietenul tău" else "$name wants to be your friend"

    fun message(name: String, lang: Lang) = if (lang == Lang.RO)
        "Dacă acceptați, vă vedeți pe hartă când sunteți în aceeași zonă de schi și vă regrupați ușor."
    else "If you accept, you'll see each other on the map when you're at the same ski area, and regroup easily."

    fun accept(lang: Lang) = if (lang == Lang.RO) "Acceptă" else "Accept"
    fun decline(lang: Lang) = if (lang == Lang.RO) "Refuză" else "Decline"
    fun later(lang: Lang) = if (lang == Lang.RO) "Mai târziu" else "Later"

    /** The sender's side: "Waiting for Sergiu". */
    fun waiting(name: String, lang: Lang) = if (lang == Lang.RO) "Așteptăm răspunsul lui $name" else "Waiting for $name"

    fun cancel(lang: Lang) = if (lang == Lang.RO) "Anulează cererea" else "Cancel request"

    fun accepted(name: String, lang: Lang) = if (lang == Lang.RO) "Tu și $name sunteți acum prieteni." else "You and $name are now friends."

    fun sectionTitle(lang: Lang) = if (lang == Lang.RO) "Cereri de prietenie" else "Friend requests"

    /** What to tell the sender after POST /api/friend-requests. */
    fun sendResult(reply: SendRequestReply, typed: String, lang: Lang): String {
        val ro = lang == Lang.RO
        val name = reply.request?.to?.name ?: reply.friend?.name ?: typed
        return when (reply.status) {
            "sent" -> if (ro) "Cerere trimisă. $name o vede data viitoare când deschide Pistio." else "Request sent. $name will see it next time they open Pistio."
            "accepted" -> accepted(name, lang)
            "already_friends" -> if (ro) "Tu și $name sunteți deja prieteni." else "You and $name are already friends."
            else -> if (ro) "Nu am găsit pe nimeni cu adresa asta. Trimite-i un link de invitație." else "No one found with that email. Send them an invite link instead."
        }
    }

    /** A typed text that should be searched as an email rather than a name. */
    fun looksLikeEmail(s: String): Boolean {
        val t = s.trim()
        val at = t.indexOf('@')
        return at > 0 && at == t.lastIndexOf('@') && t.indexOf('.', at) > at + 1 && !t.endsWith('.') && t.none { it.isWhitespace() }
    }

    /** Push notification text when the app builds it itself (Android). */
    fun pushTitle(kind: String, name: String, lang: Lang): String =
        if (kind == "friend_accepted") acceptedTitle(name, lang)
        else title(name, lang)
}
