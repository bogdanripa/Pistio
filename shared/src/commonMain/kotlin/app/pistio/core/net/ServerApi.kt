package app.pistio.core.net

import app.pistio.core.Coordinate
import app.pistio.core.TrackPoint
import app.pistio.core.community.WayVote
import app.pistio.core.conditions.ConditionsAsk
import app.pistio.core.conditions.ReportKind
import app.pistio.core.conditions.WebcamProblem
import app.pistio.core.map.ResortInfo
import app.pistio.core.presence.StayPoint
import app.pistio.core.social.AskAgain
import app.pistio.core.social.Invite
import app.pistio.core.social.ShareDestination
import app.pistio.core.PistioJson
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.math.abs
import kotlin.math.round
import kotlin.math.roundToLong

/** One call to the Pistio server, for the phone to make. [body] is JSON; [auth]: with my session. */
data class ServerCall(
    val method: String,
    val path: String,
    val body: String? = null,
    val auth: Boolean = true,
    /** How long to wait for the answer. */
    val timeoutS: Int = 15,
) {
    /** For the diagnostic log: the path without its query and without ids. */
    val shape: String get() = path.substringBefore('?').split('/')
        .joinToString("/") { if (it.length > 20 || '%' in it || (it.isNotEmpty() && it.all(Char::isDigit))) ":id" else it }
}

/**
 * Every call to the Pistio server (server/ in the repo) that both apps make: address, method and body. The phones make
 * the calls (PistioServer on each) and read the answers with [ServerReply].
 */
object ServerApi {
    // ---------------------------------------------------------------- my account (server/sessions.js)

    /** A Google ID token for a session. */
    fun signIn(idToken: String, name: String?) = post("/api/session", auth = false) { put("idToken", idToken); name?.let { put("name", it) } }

    /** Sign in with Apple. [fullName] only exists on the first sign-in. */
    fun signInApple(identityToken: String, authorizationCode: String?, fullName: String?) = post("/api/auth/apple", auth = false) {
        put("identityToken", identityToken)
        authorizationCode?.let { put("authorizationCode", it) }
        fullName?.let { put("fullName", it) }
    }

    /** The store reviewers' account: 401 bad_credentials, 429 too_many_requests, 404 not configured. */
    fun signInReview(email: String, password: String) = post("/api/auth/review", auth = false) { put("email", email); put("password", password) }

    /** The build Mac's test accounts (server/testaccounts.js). Debug builds only; the key never ships in an app. */
    fun signInTest(key: String, slot: String) = post("/api/auth/test", auth = false) { put("key", key); put("slot", slot) }

    /** Ends the session it's sent with, or every session of the account. */
    fun endSession(push: String?, everywhere: Boolean) = post("/api/session/end") {
        push?.let { put("pushToken", it) }
        if (everywhere) put("everywhere", true)
    }

    fun setName(name: String) = put("/api/me") { put("name", name) }

    /** Longer than usual: the server clears a lot, and a lost answer means asking again. */
    fun deleteAccount() = ServerCall("DELETE", "/api/me", timeoutS = 40)

    fun me() = get("/api/me")

    /** My own photo (JPEG, up to 400 KB, as Base64) instead of Google's. */
    fun uploadPhoto(base64: String) = put("/api/me/photo", timeoutS = 40) { put("image", base64) }

    /** Back to the Google photo. */
    fun deletePhoto() = delete("/api/me/photo")

    // ---------------------------------------------------------------- badges

    fun badges() = get("/api/badges")
    fun shareBadge(inviteId: String) = post("/api/badges/share") { put("id", inviteId) }

    // ---------------------------------------------------------------- friends (server/friendrequests.js, moderation.js)

    fun registerInvite(i: Invite) = post("/api/invites") {
        put("id", i.id)
        put("expiresAt", i.expiresAt)
        i.groupId?.let { put("groupId", it) }
        i.groupName?.let { put("groupName", it) }
        i.groupExpiresAt?.let { put("groupExpiresAt", it) }
    }

    fun acceptInvite(id: String) = post("/api/invites/${enc(id)}/accept")

    /** Friends, groups and friend requests; with [chat], group messages and what I have read too (server/groupchat.js). */
    fun social(chat: Boolean) = get(if (chat) "/api/social?chat=1" else "/api/social")

    /** How far my messages in [chat] have got (server/receipts.js). */
    fun messageReceipts(chat: String) = get("/api/message-receipts?chat=${enc(chat)}")

    /** People I skied near lately (or share a trip group with), not friends yet; [query] filters by name. */
    fun nearbyPeople(query: String) = get("/api/friend-requests/people?q=${enc(query)}")

    /** A request to someone from the list ([toId]) or by exact sign-in email. */
    fun sendFriendRequest(toId: String?, email: String?) = post("/api/friend-requests") {
        toId?.let { put("toId", it) }
        email?.let { put("email", it) }
    }

    fun answerFriendRequest(id: String, accept: Boolean) = post("/api/friend-requests/${enc(id)}/${if (accept) "accept" else "decline"}")

    /** "Sergiu accepted your friend request" was shown: the server won't list it again. */
    fun seenAcceptedRequest(id: String) = post("/api/friend-requests/${enc(id)}/seen")

    fun cancelFriendRequest(id: String) = delete("/api/friend-requests/${enc(id)}")

    fun removeFriend(id: String) = delete("/api/friends/${enc(id)}")

    /** Block someone: no longer friends, neither sees nor messages the other. */
    fun block(userId: String) = post("/api/blocks") { put("userId", userId) }

    fun unblock(userId: String) = delete("/api/blocks/${enc(userId)}")

    /** Report what they typed to me (the server keeps a copy of the last messages for us to read). */
    fun reportMessages(id: String, userId: String) = post("/api/message-reports") { put("id", id); put("userId", userId) }

    /** I shook my phone: who else is shaking nearby (server/shake.js). [again]: the same shake, asked once more ([AskAgain]). */
    fun shake(lat: Double?, lon: Double?, accuracy: Double?, again: Boolean = false) = post("/api/shake", timeoutS = AskAgain.ASK_S + 10) {
        put("wait", AskAgain.ASK_S)
        if (again) put("again", true)
        if (lat != null && lon != null) { put("lat", lat); put("lon", lon) }
        accuracy?.let { put("accuracy", it) }
    }

    /** I confirmed them. No answer from them yet: ask again ([AskAgain]). */
    fun pickShake(id: String) = post("/api/shake/pick", timeoutS = AskAgain.ASK_S + 10) { put("id", id); put("wait", AskAgain.ASK_S) }

    // ---------------------------------------------------------------- groups (server/groups.js)

    /** The id is made on the phone, so a retry is harmless. */
    fun createGroup(id: String, name: String, memberIds: List<String>) =
        post("/api/groups") { put("id", id); put("name", name); strings("memberIds", memberIds) }

    fun addGroupMembers(groupId: String, memberIds: List<String>) =
        post("/api/groups/${enc(groupId)}/members") { strings("memberIds", memberIds) }

    fun removeGroupMember(groupId: String, userId: String) = delete("/api/groups/${enc(groupId)}/members/${enc(userId)}")
    fun renameGroup(groupId: String, name: String) = put("/api/groups/${enc(groupId)}") { put("name", name) }
    fun leaveGroup(id: String) = post("/api/groups/${enc(id)}/leave")

    /** The group's link, made once and kept for the group's life; [reset] (creator only) replaces it. */
    fun groupLink(groupId: String, reset: Boolean) = post("/api/groups/${enc(groupId)}/link") { if (reset) put("reset", true) }

    /** The creator turns the link off: whoever has it can't join any more. */
    fun turnOffGroupLink(groupId: String) = delete("/api/groups/${enc(groupId)}/link")

    // ---------------------------------------------------------------- live locations and rides

    /**
     * Friends at the same ski area as me. [here]: where I am now and which ski area ([area]), for before my day starts
     * (my last shared position is old then); used by the server for that check only, never stored. [live]: my friends
     * may read "last seen" from this call too (LiveFriends.checksIn).
     */
    fun locations(here: Coordinate?, area: String?, live: Boolean = false) = get("/api/locations" + (here?.let {
        "?lat=${fixed5(it.latitude)}&lon=${fixed5(it.longitude)}" + (area?.let { a -> "&area=${enc(a)}" } ?: "")
    } ?: if (live) "?live=1" else ""))

    /** I'm navigating to [d] and share it with friends live at this ski area (server/rideshare.js). */
    fun createShare(d: ShareDestination, area: String?) = post("/api/shares") {
        put("destination", Json.parseToJsonElement(PistioJson.encodeShareDestination(d)))
        area?.let { put("area", it) }
    }

    /** Friends' shares I can follow, the one I follow, and my own with its followers. */
    fun shares() = get("/api/shares")
    fun followShare(id: String) = post("/api/shares/${enc(id)}/follow")
    fun unfollowShare(id: String) = delete("/api/shares/${enc(id)}/follow")
    fun endShare(id: String) = post("/api/shares/${enc(id)}/end")

    /** A meeting point for these people, each guided there by their own phone (server/meetups.js), and for [groupId]'s chat. They come back with [shares]. */
    fun createMeetUp(m: app.pistio.core.social.MeetUp, groupId: String? = null) = post("/api/meetups") {
        put("id", m.id); put("destination", Json.parseToJsonElement(PistioJson.encodeShareDestination(m.destination)))
        m.area?.let { put("area", it) }
        groupId?.let { put("groupId", it) }
        strings("people", m.people.map { it.id }); put("at", m.createdAt)
    }
    /** [status]: MeetUps.GOING, DECLINED or HERE. */
    fun answerMeetUp(id: String, status: String) = post("/api/meetups/${enc(id)}/answer") { put("status", status) }
    fun endMeetUp(id: String) = post("/api/meetups/${enc(id)}/end")

    /** Just arrived at a ski area: friends skiing here right now. My position is used for the check only. */
    fun arrival(area: String, at: Coordinate) = post("/api/arrival") { put("area", area); put("lat", at.latitude); put("lon", at.longitude) }

    // ---------------------------------------------------------------- the ski area (server/conditions.js)

    /** What people say about slopes and lifts at [area], after my own [vote] when there is one. */
    fun wayReports(area: String, vote: WayVote?) =
        if (vote == null) get("/api/community/reports?area=${enc(area)}") else ServerCall("PUT", "/api/community/reports", vote.body())

    /** Asked only when a panel or page opens, or the app comes to the front at a ski area. */
    fun conditions(q: ConditionsAsk) = get(q.path)

    /**
     * "How is it?" [from] where I stood when I tapped, since it may wait for a signal. 403 not_on_the_slopes unless the
     * server knows I'm recording around there.
     */
    fun reportCondition(kind: ReportKind, from: TrackPoint) = post("/api/conditions/reports") {
        put("kind", kind.wire)
        put("lat", from.coordinate.latitude)
        put("lon", from.coordinate.longitude)
        from.altitude?.let { put("alt", it) }
        put("at", from.time)
    }

    fun suggestWebcam(name: String, at: Coordinate, url: String, isImage: Boolean) = post("/api/webcams") {
        put("name", name)
        put("lat", at.latitude)
        put("lon", at.longitude)
        put(if (isImage) "imageUrl" else "pageUrl", url)
    }

    fun reportWebcam(id: String, problem: WebcamProblem) = post("/api/webcams/${enc(id)}/report") { put("reason", problem.key) }

    /** Live waits at [area]. */
    fun liveQueues(area: String) = get("/api/queues?area=${enc(area)}")

    /** What the resort says is open. [here]: I'm at that ski area now, so the server may start reading its page. Never a position. */
    fun liveBoard(area: String, here: Boolean) = get("/api/live?area=${enc(area)}" + if (here) "&here=1" else "")

    // ---------------------------------------------------------------- events (server/events.js)

    /** Every listing ahead, with who it's for; and one by its address. No sign-in needed. */
    fun events() = ServerCall("GET", "/api/events", auth = false)
    fun event(slug: String) = ServerCall("GET", "/api/events/${enc(slug)}", auth = false)
    fun savedEvents() = get("/api/event-saves")

    /** [friends]: "I'm going" was tapped where it says that friends see it. */
    fun saveEvent(id: String, on: Boolean, friends: Boolean): ServerCall {
        val path = "/api/event-saves/${enc(id)}"
        return if (!on) delete(path) else if (friends) put(path) { put("friends", true) } else ServerCall("PUT", path)
    }

    fun sawEvents(ids: List<String>) = post("/api/events/seen") { strings("ids", ids) }
    fun reportEventMessage(id: String) = post("/api/event-messages/${enc(id)}/report")
    fun homeCountry() = get("/api/home-country")
    fun setHomeCountry(code: String?) = put("/api/home-country") { put("country", code?.let(::JsonPrimitive) ?: JsonNull) }

    /**
     * Where a new skier is, once, for Pistio's team (the page "How do you ski?" says so): rounded to 0.05 degrees, about
     * 5 km, and [area], the ski area they're at.
     */
    fun firstPlace(lat: Double, lon: Double, area: String?) = put("/api/first-place") {
        put("lat", round(lat * 20) / 20); put("lon", round(lon * 20) / 20)
        area?.let { put("area", it) }
    }

    /** The country this phone's connection comes from, only to fill in "Where do you live?". */
    fun connectionCountry() = get("/api/country-guess")

    // ---------------------------------------------------------------- notifications (server/reengage.js, briefing.js)

    /**
     * This phone's push token, so friend requests reach it while Pistio is closed. [platform]: ios or android; [env]:
     * sandbox or production, iPhone only. [build] and [channel], so a newer build is announced once. [receipts]: this
     * app confirms the messages a push brings. Every app from here on shows typed messages and group chat.
     */
    fun putPushToken(token: String, platform: String, env: String?, lang: String, build: Int, channel: String?, receipts: Boolean, tz: String) =
        put("/api/push-token") {
            put("token", token)
            put("platform", platform)
            env?.let { put("env", it) }
            put("lang", lang)
            put("build", build)
            channel?.let { put("channel", it) }
            put("texts", true)
            put("chat", true)
            if (receipts) put("receipts", true)
            put("tz", tz)
        }

    fun deletePushToken(token: String) = delete("/api/push-token") { put("token", token) }

    fun notificationPrefs() = get("/api/notifications")
    fun setNotificationPref(key: String, on: Boolean) = put("/api/notifications") { put(key, on) }

    /** The ski area I'm staying at (not where I am), for the 7 AM weather briefing. */
    fun putStay(token: String, area: ResortInfo, top: StayPoint, tz: String, monitored: Boolean, seenAt: Double) = put("/api/stay") {
        val c = area.box.center
        put("token", token)
        put("area", area.id)
        put("areaName", area.name)
        put("lat", c.latitude)
        put("lon", c.longitude)
        put("top", buildJsonObject { put("lat", top.lat); put("lon", top.lon); top.alt?.let { put("alt", it) } })
        put("tz", tz)
        put("monitored", monitored)
        put("seenAt", seenAt)
    }

    fun deleteStay(token: String) = delete("/api/stay") { put("token", token) }

    // ---------------------------------------------------------------- the app itself

    /** The newest build on [channel]: appstore, testflight, play or apk. */
    fun latestBuild(channel: String) = ServerCall("GET", "/api/app/latest?channel=${enc(channel)}", auth = false, timeoutS = 10)

    /** A ski day in the backup (server/backup.js), for GET, PUT and DELETE. */
    fun backupPath(id: String, rev: String): String = "/api/backup/days/${enc(id)}/${enc(rev)}"

    // ---------------------------------------------------------------- ski-area maps (server/maps.js)

    /** The slopes and lifts of [info]: [query] is what the public OpenStreetMap servers would be asked. */
    fun area(info: ResortInfo, query: String) = post("/api/area", auth = false, timeoutS = 60) {
        put("id", info.id)
        put("name", info.name)
        put("bbox", JsonArray(info.box.run { listOf(minLatitude, minLongitude, maxLatitude, maxLongitude) }.map(::JsonPrimitive)))
        put("query", query)
    }

    // ----------------------------------------------------------------

    private fun get(path: String) = ServerCall("GET", path)

    private fun post(path: String, auth: Boolean = true, timeoutS: Int = 15, body: (JsonObjectBuilder.() -> Unit)? = null) =
        ServerCall("POST", path, body?.let { buildJsonObject(it).toString() }, auth, timeoutS)

    private fun put(path: String, timeoutS: Int = 15, body: JsonObjectBuilder.() -> Unit) =
        ServerCall("PUT", path, buildJsonObject(body).toString(), timeoutS = timeoutS)

    private fun delete(path: String, body: (JsonObjectBuilder.() -> Unit)? = null) =
        ServerCall("DELETE", path, body?.let { buildJsonObject(it).toString() })

    private fun JsonObjectBuilder.strings(key: String, list: List<String>) = put(key, JsonArray(list.map(::JsonPrimitive)))

    /** One part of a path, or a value in a query: everything but letters, digits and -._~ is escaped. */
    internal fun enc(s: String): String = buildString {
        for (b in s.encodeToByteArray()) {
            val c = (b.toInt() and 0xff).toChar()
            if (c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9' || c in "-._~") append(c)
            else append('%').append((b.toInt() and 0xff).toString(16).uppercase().padStart(2, '0'))
        }
    }

    /** 46.12345: about a metre, and never 1.0E-5. */
    internal fun fixed5(v: Double): String {
        val n = (abs(v) * 100_000).roundToLong()
        return (if (v < 0 && n > 0) "-" else "") + "${n / 100_000}." + (n % 100_000).toString().padStart(5, '0')
    }
}
