package app.pistio.android.data

import android.content.Context
import app.pistio.core.Coordinate
import app.pistio.core.account.AccountDeletion
import app.pistio.core.account.PendingSignOut
import app.pistio.core.account.SignOut
import app.pistio.core.activity.ActivityKind
import app.pistio.core.social.Friend as SocialFriend
import app.pistio.core.social.Invite
import app.pistio.core.social.SkiGroup
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * The Pistio friends server (server/ in the repo, on the same host as the website). It turns an
 * opened invite into a friendship on both phones and passes live locations between friends.
 *
 * Signing in trades a Google ID token (valid an hour) for a Pistio session token kept on the phone.
 */
class PistioServer(context: Context) {
    private val prefs = context.getSharedPreferences("server", Context.MODE_PRIVATE)

    val hasSession: Boolean get() = token != null
    private var token: String?
        get() = prefs.getString("token", null)
        set(v) { prefs.edit().apply { if (v == null) remove("token") else putString("token", v) }.apply() }

    class Error(val status: Int, val code: String) : Exception("$status $code")

    /**
     * The server said this phone's session is no longer valid (401 on a call that sent one). The token
     * is already forgotten, so every poll stops on its own; the app re-establishes the session once or
     * shows signed-out. True when it was signed out from another phone.
     */
    @Volatile var onSessionLost: ((Boolean) -> Unit)? = null
    /**
     * Signed out from another phone: only signing in again brings the session back. Kept across launches; the app
     * shows the sign-in screen as soon as no ski day is being recorded.
     */
    var signedOutElsewhere: Boolean
        get() = prefs.getBoolean("signedOutElsewhere", false)
        set(v) { prefs.edit().apply { if (v) putBoolean("signedOutElsewhere", true) else remove("signedOutElsewhere") }.apply() }
    @Volatile private var deletingAccount = false

    /**
     * The name friends already know this account by, from the sign-in that just happened; null for a new account.
     * Taken once ([takeKnownName]).
     */
    @Volatile private var knownName: String? = null
    fun takeKnownName(): String? = knownName.also { knownName = null }

    private fun signedIn(reply: JSONObject) {
        knownName = reply.optJSONObject("user")?.takeIf { it.optBoolean("known") }?.optString("name")?.takeIf { it.isNotBlank() }
        token = reply.getString("token")
        signedOutElsewhere = false
    }

    suspend fun signIn(idToken: String, name: String?): Boolean = runCatching {
        sendSignOuts()
        val r = call("POST", "/api/session", JSONObject().put("idToken", idToken).apply { if (name != null) put("name", name) }, auth = false)
        signedIn(r)
        true
    }.getOrDefault(false)

    /**
     * Store reviewer sign-in (Play reviewers can't use Google): email and password for the one review
     * account. On success the session is kept like any other; returns the server's user id and name.
     * Fails with [Error] (401 bad_credentials, 429 too_many_requests, 404 not configured) or an IO error.
     */
    suspend fun signInReview(email: String, password: String): Pair<String, String> {
        sendSignOuts()
        val r = call("POST", "/api/auth/review", JSONObject().put("email", email).put("password", password), auth = false)
        val user = r.getJSONObject("user")
        signedIn(r)
        return user.getString("id") to user.optString("name", "Play Reviewer")
    }

    /**
     * The build Mac's test accounts (server/testaccounts.js): a real session for `google:pistio-test-<slot>`.
     * Debug builds only (the caller checks); the key comes from the Mac, never from the repo.
     */
    suspend fun signInTest(key: String, slot: String): Pair<String, String> {
        sendSignOuts()
        val r = call("POST", "/api/auth/test", JSONObject().put("key", key).put("slot", slot), auth = false)
        val user = r.getJSONObject("user")
        signedIn(r)
        return user.getString("id") to user.optString("name", "Test")
    }

    // Signing out (server/sessions.js)

    private var signOuts: List<PendingSignOut>
        get() = SignOut.decode(prefs.getString("pendingSignOuts", null))
        set(v) { prefs.edit().apply { if (v.isEmpty()) remove("pendingSignOuts") else putString("pendingSignOuts", SignOut.encode(v)) }.apply() }
    private val signOutsLock = Any()
    private val sendingSignOuts = Mutex()

    /** At once on this phone, signal or not; the server hears it with the next [sendSignOuts]. */
    fun signOut(pushToken: String?) {
        signedOutElsewhere = false
        knownName = null
        val t = token ?: return
        token = null
        synchronized(signOutsLock) { signOuts = SignOut.add(signOuts, t, pushToken) }
    }

    /** Tells the server about sign-outs it hasn't confirmed. Nothing waiting: no call. */
    suspend fun sendSignOuts() {
        if (signOuts.isEmpty()) return
        sendingSignOuts.withLock {
            for (p in signOuts) {
                if (!SignOut.done(endSession(p.token, p.push))) break
                synchronized(signOutsLock) { signOuts = SignOut.remove(signOuts, p.token) }
            }
        }
    }

    /** Every phone of this account, this one included. The HTTP status (0: no answer); only a 200 signed anything out. */
    suspend fun signOutEverywhere(): Int {
        val t = token ?: return 401
        val status = endSession(t, everywhere = true)
        if (status == 200 && token == t) token = null
        return status
    }

    private suspend fun endSession(t: String, push: String? = null, everywhere: Boolean = false): Int {
        val body = JSONObject().apply { if (push != null) put("pushToken", push); if (everywhere) put("everywhere", true) }
        val (status, reply) = raw("POST", "/api/session/end", body.toString(), t) ?: return 0
        // A success that isn't the server's (a Wi-Fi login page) signed nothing out.
        if (status == 200 && runCatching { JSONObject(reply).optBoolean("ok") }.getOrDefault(false).not()) return -1
        return status
    }

    suspend fun setName(name: String) { call("PUT", "/api/me", JSONObject().put("name", name)) }

    /**
     * Asks the server to forget the account. The session is dropped only once it confirmed (or was gone
     * already). [renew] opens a new session when this one isn't valid any more; the deletion is then
     * asked once more.
     */
    suspend fun deleteAccount(renew: suspend () -> Boolean): AccountDeletion.Outcome {
        deletingAccount = true
        try {
            var r = askDeletion()
            if (r == AccountDeletion.Outcome.SIGNED_OUT && renew()) r = askDeletion()
            if (r == AccountDeletion.Outcome.CONFIRMED) token = null
            app.pistio.android.Diag.log("account", "delete", mapOf("result" to r.name),
                if (r == AccountDeletion.Outcome.CONFIRMED) "info" else "warn")
            return r
        } finally {
            deletingAccount = false
        }
    }

    private suspend fun askDeletion(): AccountDeletion.Outcome = try {
        // Longer than usual: the server clears a lot, and a lost answer means asking again.
        AccountDeletion.result(200, call("DELETE", "/api/me", timeoutMs = 40_000).optBoolean("ok"))
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: Exception) {
        AccountDeletion.result(status(e), ok = false)
    }

    data class Badge(val title: String, val days: Int, val requiredDays: Int, val activated: Int,
                     val requiredFriends: Int, val remaining: Int, val badge: Int?, val earnedOn: String?)

    suspend fun founderBadge(): Badge {
        if (DemoSwitch.demoBadge) return Badge("Founding Skier", 3, 3, 2, 2, 900, 42, "2026-12-20")
        val list = call("GET", "/api/badges").getJSONArray("badges")
        val b = (0 until list.length()).map { list.getJSONObject(it) }.first { it.getString("kind") == "founding_skier" }
        return Badge(b.getString("title"), b.getInt("days"), b.getInt("requiredDays"), b.getInt("activated"),
            b.getInt("requiredFriends"), b.getInt("remaining"), b.optInt("badge").takeIf { it > 0 },
            if (b.isNull("earnedOn")) null else b.getString("earnedOn"))
    }

    suspend fun prepareBadgeShare(i: Invite) {
        if (DemoSwitch.demoBadge) return
        registerInvite(i)
        call("POST", "/api/badges/share", JSONObject().put("id", i.id))
    }

    suspend fun registerInvite(i: Invite) {
        call("POST", "/api/invites", JSONObject().put("id", i.id).put("expiresAt", i.expiresAt).apply {
            i.groupId?.let { put("groupId", it) }
            i.groupName?.let { put("groupName", it) }
            i.groupExpiresAt?.let { put("groupExpiresAt", it) }
        })
    }

    /** Friends and groups as the server knows them. */
    data class SocialState(val friends: List<SocialFriend>, val groups: List<SkiGroup>)

    suspend fun accept(inviteId: String): SocialState = state(call("POST", "/api/invites/${enc(inviteId)}/accept"))

    suspend fun social(): SocialState = state(call("GET", "/api/social"))

    /** Friends, groups and the friend requests waiting for an answer, in one call. */
    suspend fun socialAndRequests(): Triple<SocialState, app.pistio.core.social.FriendRequests, String> {
        // With group messages and what I have read (server/groupchat.js).
        val o = call("GET", "/api/social?chat=1")
        val raw = o.toString()
        return Triple(state(o), app.pistio.core.PistioJson.decodeFriendRequests(raw), raw)
    }

    /** How far my messages in [chat] have got (server/receipts.js), as it came. */
    suspend fun messageReceipts(chat: String): String = call("GET", "/api/message-receipts?chat=${enc(chat)}").toString()

    // Friend requests (server/friendrequests.js)

    /** People I skied near lately (or share a trip group with), not friends yet; [query] filters by name. */
    suspend fun nearbyPeople(query: String): List<app.pistio.core.social.NearbyPerson> =
        app.pistio.core.PistioJson.decodeNearbyPeople(call("GET", "/api/friend-requests/people?q=${enc(query)}").toString())

    /** A request to someone from the list ([toId]) or by exact sign-in email. Returns the reply and its raw JSON. */
    suspend fun sendFriendRequest(toId: String?, email: String?): Pair<app.pistio.core.social.SendRequestReply, String> {
        val raw = call("POST", "/api/friend-requests", JSONObject().apply {
            toId?.let { put("toId", it) }
            email?.let { put("email", it) }
        }).toString()
        return app.pistio.core.PistioJson.decodeSendRequest(raw) to raw
    }

    /** Accept or decline one I received; the raw reply carries friends, groups and the requests left. */
    suspend fun answerFriendRequest(id: String, accept: Boolean): String =
        call("POST", "/api/friend-requests/${enc(id)}/${if (accept) "accept" else "decline"}").toString()

    /** "Sergiu accepted your friend request" was shown: the server won't list it again. */
    suspend fun seenAcceptedRequest(id: String): String = call("POST", "/api/friend-requests/${enc(id)}/seen").toString()

    suspend fun cancelFriendRequest(id: String): String = call("DELETE", "/api/friend-requests/${enc(id)}").toString()

    /** Friends and groups from a raw reply that has them (accept), or null. */
    fun stateOrNull(raw: String): SocialState? = runCatching { JSONObject(raw).takeIf { it.has("friends") }?.let { state(it) } }.getOrNull()

    /** This phone's FCM token, so friend requests reach it while Pistio is closed. */
    suspend fun putPushToken(token: String, lang: String, build: Int, channel: String?) {
        // With this build and where it came from (Play or the website), so a newer build is announced once.
        call("PUT", "/api/push-token", JSONObject().put("token", token).put("platform", "android").put("lang", lang)
            // This build shows typed messages (older ones get them as a plain notification).
            .put("texts", true)
            // Reminders about saved events come at a good hour here.
            .put("tz", java.util.TimeZone.getDefault().id)
            // And has group chat (older ones get a group's message as a plain notification).
            .put("chat", true)
            .put("build", build).apply { if (channel != null) put("channel", channel) })
        synchronized(signOutsLock) { if (signOuts.isNotEmpty()) signOuts = SignOut.keepPush(signOuts) }
    }

    suspend fun deletePushToken(token: String) { runCatching { call("DELETE", "/api/push-token", JSONObject().put("token", token)) } }

    suspend fun removeFriend(id: String) { call("DELETE", "/api/friends/${enc(id)}") }

    // Blocking and reporting (server/moderation.js)

    /** Block someone: no longer friends, neither sees nor messages the other. The raw reply lists who I blocked. */
    suspend fun block(userId: String): String = call("POST", "/api/blocks", JSONObject().put("userId", userId)).toString()

    suspend fun unblock(userId: String): String = call("DELETE", "/api/blocks/${enc(userId)}").toString()

    /** Report what they typed to me (the server keeps a copy of the last messages for us to read). */
    suspend fun reportMessages(id: String, userId: String) {
        call("POST", "/api/message-reports", JSONObject().put("id", id).put("userId", userId))
    }

    suspend fun leaveGroup(id: String) { call("POST", "/api/groups/${enc(id)}/leave") }

    // Groups (server/groups.js)

    /** A lasting group with some of my friends (the id is made on the phone, so a retry is harmless). */
    suspend fun createGroup(id: String, name: String, memberIds: List<String>): SocialState =
        state(call("POST", "/api/groups", JSONObject().put("id", id).put("name", name).put("memberIds", JSONArray(memberIds))))

    suspend fun addGroupMembers(groupId: String, memberIds: List<String>): SocialState =
        state(call("POST", "/api/groups/${enc(groupId)}/members", JSONObject().put("memberIds", JSONArray(memberIds))))

    suspend fun removeGroupMember(groupId: String, userId: String): SocialState =
        state(call("DELETE", "/api/groups/${enc(groupId)}/members/${enc(userId)}"))

    suspend fun renameGroup(groupId: String, name: String): SocialState =
        state(call("PUT", "/api/groups/${enc(groupId)}", JSONObject().put("name", name)))

    /** The group's link, made once and kept for the group's life; [reset] (creator only) replaces it. */
    suspend fun groupLink(groupId: String, reset: Boolean = false): Invite {
        val o = call("POST", "/api/groups/${enc(groupId)}/link", JSONObject().apply { if (reset) put("reset", true) }).getJSONObject("invite")
        return Invite(o.getString("id"), o.getString("fromId"), o.optString("fromName"), groupId, o.optString("groupName").takeIf { it.isNotEmpty() },
            null, null, o.optDouble("createdAt", app.pistio.core.Time.now()), o.getDouble("expiresAt"), link = true)
    }

    suspend fun turnOffGroupLink(groupId: String) { call("DELETE", "/api/groups/${enc(groupId)}/link") }

    suspend fun putLocation(c: Coordinate, altitude: Double?, activity: ActivityKind, way: String?, battery: Int?, area: String? = null,
                            dayStart: Double? = null, areaName: String? = null) {
        call("PUT", "/api/location", JSONObject().put("lat", c.latitude).put("lon", c.longitude).put("activity", activity.name).apply {
            altitude?.let { put("alt", it) }
            way?.let { put("way", it) }
            battery?.let { put("battery", it) }
            area?.let { put("area", it) }
            // When my recording started: the server tells friends at the same area once ("Filip started skiing").
            dayStart?.let { put("dayStart", it) }
            areaName?.let { put("areaName", it) }
        })
    }

    /** Whether I hear when friends start skiing. */
    suspend fun setNotifications(friendDays: Boolean) { call("PUT", "/api/notifications", JSONObject().put("friendDays", friendDays)) }

    suspend fun wayReports(area: String, vote: app.pistio.core.community.WayVote?): String {
        val path = "/api/community/reports"
        return if (vote == null) call("GET", "$path?area=${enc(area)}").toString()
            else call("PUT", path, JSONObject(vote.body())).toString()
    }

    // Conditions, webcams, notification settings, arrival (server/conditions.js, reengage.js).

    /** GET /api/conditions: asked only when a panel or page opens (or the app comes to the front at a ski area). */
    suspend fun conditions(q: app.pistio.core.conditions.ConditionsAsk): app.pistio.core.conditions.ResortConditions =
        app.pistio.core.PistioJson.decodeConditions(call("GET", q.path).toString()) ?: throw Error(0, "bad_reply")

    /** "How is it?": 403 not_on_the_slopes unless I'm recording at a ski area. */
    suspend fun reportCondition(kind: app.pistio.core.conditions.ReportKind) {
        call("POST", "/api/conditions/reports", JSONObject().put("kind", kind.wire))
    }

    suspend fun suggestWebcam(name: String, at: Coordinate, url: String, isImage: Boolean) {
        call("POST", "/api/webcams", JSONObject().put("name", name).put("lat", at.latitude).put("lon", at.longitude)
            .put(if (isImage) "imageUrl" else "pageUrl", url))
    }

    suspend fun reportWebcam(id: String, problem: app.pistio.core.conditions.WebcamProblem) {
        call("POST", "/api/webcams/${enc(id)}/report", JSONObject().put("reason", problem.key))
    }

    // Events (server/events.js)

    /** Every listing ahead, with who it's for; and one by its address. No sign-in needed. */
    suspend fun events(): String = call("GET", "/api/events", auth = false).toString()
    suspend fun event(slug: String): String = call("GET", "/api/events/${enc(slug)}", auth = false).toString()
    suspend fun savedEvents(): String = call("GET", "/api/event-saves").toString()
    suspend fun reportEventMessage(id: String) { call("POST", "/api/event-messages/${enc(id)}/report") }
    /** [friends]: "I'm going" was tapped where it says that friends see it. */
    suspend fun saveEvent(id: String, on: Boolean, friends: Boolean) { call(if (on) "PUT" else "DELETE", "/api/event-saves/${enc(id)}", if (on && friends) JSONObject().put("friends", true) else null) }
    suspend fun sawEvents(ids: List<String>) { call("POST", "/api/events/seen", JSONObject().put("ids", JSONArray(ids))) }
    suspend fun homeCountry(): String? = call("GET", "/api/home-country").country()
    suspend fun setHomeCountry(code: String?) { call("PUT", "/api/home-country", JSONObject().put("country", code ?: JSONObject.NULL)) }
    /** The country this phone's connection comes from, only to fill in "Where do you live?". */
    suspend fun connectionCountry(): String? = runCatching { call("GET", "/api/country-guess").country() }.getOrNull()
    private fun JSONObject.country(): String? = if (isNull("country")) null else optString("country").takeIf { it.isNotEmpty() }

    suspend fun notificationPrefs(): app.pistio.core.notify.NotifyPrefs =
        app.pistio.core.PistioJson.decodeNotificationPrefs(call("GET", "/api/notifications").toString()) ?: throw Error(0, "bad_reply")

    suspend fun setNotificationPref(key: String, on: Boolean): app.pistio.core.notify.NotifyPrefs =
        app.pistio.core.PistioJson.decodeNotificationPrefs(call("PUT", "/api/notifications", JSONObject().put(key, on)).toString())
            ?: throw Error(0, "bad_reply")

    /** The ski area I'm staying at (not where I am), for the 7 AM weather briefing (server/briefing.js). */
    suspend fun putStay(token: String, area: app.pistio.core.map.ResortInfo, top: app.pistio.core.presence.StayPoint, tz: String,
                        monitored: Boolean, seenAt: Double) {
        val c = area.box.center
        call("PUT", "/api/stay", JSONObject().put("token", token).put("area", area.id).put("areaName", area.name)
            .put("lat", c.latitude).put("lon", c.longitude)
            .put("top", JSONObject().put("lat", top.lat).put("lon", top.lon).apply { top.alt?.let { put("alt", it) } })
            .put("tz", tz).put("monitored", monitored).put("seenAt", seenAt))
    }

    suspend fun deleteStay(token: String) { call("DELETE", "/api/stay", JSONObject().put("token", token)) }

    /** Just arrived at a ski area: friends skiing here right now. My position is used for the check only. */
    suspend fun arrival(area: String, at: Coordinate): List<app.pistio.core.notify.ArrivalFriend> =
        app.pistio.core.PistioJson.decodeArrival(call("POST", "/api/arrival",
            JSONObject().put("area", area).put("lat", at.latitude).put("lon", at.longitude)).toString())

    data class Location(
        val id: String, val name: String, val position: Coordinate?, val activity: ActivityKind?, val way: String?,
        val battery: Int?, val paused: Boolean, val updatedAt: Double,
        /** Recording a day right now (null from an older server). */
        val skiing: Boolean? = null,
        val charging: Boolean? = null,
        /** Where they're navigating to, with their ETA (servers from before this field send none). */
        val heading: app.pistio.core.social.HeadingTo? = null,
        /** Standing on the same spot since (epoch s), null while moving (servers from before this field send none). */
        val stillSince: Double? = null,
        /** A friend, or only in a group with me (shown in group mode only). Older servers: friends only. */
        val isFriend: Boolean = true,
    )

    /**
     * Friends at the same ski area as me. [here]: where I am now and which ski area, for before my day starts (my
     * last shared position is old then); used by the server for that check only, never stored.
     */
    suspend fun locations(here: Pair<Coordinate, String?>? = null): List<Location> {
        val query = here?.let { (c, area) ->
            "?lat=" + "%.5f".format(java.util.Locale.ROOT, c.latitude) + "&lon=" + "%.5f".format(java.util.Locale.ROOT, c.longitude) +
                (area?.let { "&area=" + java.net.URLEncoder.encode(it, "UTF-8") } ?: "")
        } ?: ""
        val arr = call("GET", "/api/locations$query").getJSONArray("friends")
        return (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            Location(
                id = o.getString("id"), name = o.getString("name"),
                position = if (o.has("lat")) Coordinate(o.getDouble("lat"), o.getDouble("lon")) else null,
                activity = o.optString("activity").takeIf { it.isNotEmpty() }?.let { runCatching { ActivityKind.valueOf(it) }.getOrNull() },
                way = o.optString("way").takeIf { it.isNotEmpty() },
                battery = if (o.has("battery")) o.getInt("battery") else null,
                charging = if (o.has("charging")) o.getBoolean("charging") else null,
                paused = o.optBoolean("paused"), updatedAt = o.getDouble("updatedAt"),
                skiing = if (o.has("skiing")) o.getBoolean("skiing") else null,
                heading = app.pistio.core.social.HeadingTo.decode(o.optJSONObject("heading")?.toString()),
                stillSince = if (o.has("stillSince")) o.getDouble("stillSince") else null,
                isFriend = o.optBoolean("friend", true),
            )
        }
    }

    // Share a ride (server/rideshare.js). Never called with a local (debug) share.

    /** I'm navigating to [d] and share it with friends live at this ski area. */
    suspend fun createShare(d: app.pistio.core.social.ShareDestination, area: String?): app.pistio.core.social.RideShare =
        app.pistio.core.PistioJson.decodeRideShare(call("POST", "/api/shares", JSONObject()
            .put("destination", JSONObject(app.pistio.core.PistioJson.encodeShareDestination(d)))
            .apply { area?.let { put("area", it) } }).toString())

    /** Friends' shares I can follow, the one I follow, and my own with its followers. */
    suspend fun shares(): app.pistio.core.social.RideSharesReply =
        app.pistio.core.PistioJson.decodeRideShares(call("GET", "/api/shares").toString())

    suspend fun followShare(id: String): app.pistio.core.social.RideShare =
        app.pistio.core.PistioJson.decodeRideShare(call("POST", "/api/shares/${enc(id)}/follow").toString())

    suspend fun unfollowShare(id: String) { call("DELETE", "/api/shares/${enc(id)}/follow") }

    suspend fun endShare(id: String) { call("POST", "/api/shares/${enc(id)}/end") }

    /** My picture as friends see it (a URL or a /api/photos path), and whether I uploaded it. */
    suspend fun me(): Pair<String?, Boolean> {
        val o = call("GET", "/api/me")
        return o.optString("picture").takeIf { it.isNotEmpty() } to o.optBoolean("customPhoto")
    }

    /** Uploads my own photo (JPEG, ≤400 KB) instead of Google's; returns the new picture. */
    suspend fun uploadPhoto(jpeg: ByteArray): String? =
        call("PUT", "/api/me/photo", JSONObject().put("image", android.util.Base64.encodeToString(jpeg, android.util.Base64.NO_WRAP)),
            timeoutMs = 40_000).optString("picture").takeIf { it.isNotEmpty() }

    /** Back to the Google photo; returns it (null if there's none). */
    suspend fun deletePhoto(): String? = call("DELETE", "/api/me/photo").optString("picture").takeIf { it.isNotEmpty() }

    /** Someone who shook their phone at the same moment nearby. */
    data class ShakePerson(val id: String, val name: String, val picture: String? = null)

    /** I shook my phone: who else shook at the same moment nearby (iPhone or Android). Waits up to ~10 s. */
    suspend fun shake(lat: Double?, lon: Double?, accuracy: Double?): List<ShakePerson> {
        app.pistio.android.Diag.log("shake", "shake", mapOf("accuracy" to accuracy))
        val body = JSONObject().apply {
            if (lat != null && lon != null) { put("lat", lat); put("lon", lon) }
            accuracy?.let { put("accuracy", it) }
        }
        return call("POST", "/api/shake", body, timeoutMs = 25_000).optJSONArray("people")?.objects().orEmpty()
            .map { ShakePerson(it.getString("id"), it.optString("name"), it.optString("picture").takeIf { s -> s.isNotEmpty() }) }
    }

    /** I confirmed them: friends (the new state) once they confirm me too within ~30 s, else null. */
    suspend fun pickShake(id: String): SocialState? {
        val o = call("POST", "/api/shake/pick", JSONObject().put("id", id), timeoutMs = 45_000)
        return if (o.optBoolean("matched")) state(o) else null
    }

    private fun state(o: JSONObject): SocialState {
        val friends = o.getJSONArray("friends").objects().map {
            SocialFriend(it.getString("id"), it.getString("name"), it.getDouble("since"), it.optString("viaInvite").takeIf { s -> s.isNotEmpty() },
                it.optString("picture").takeIf { s -> s.isNotEmpty() })
        }
        val groups = o.getJSONArray("groups").objects().map {
            val members = it.getJSONArray("memberIds")
            val people = it.optJSONArray("members")?.objects().orEmpty().map { m ->
                app.pistio.core.social.GroupMember(m.getString("id"), m.optString("name"), m.optString("picture").takeIf { s -> s.isNotEmpty() })
            }
            SkiGroup(it.getString("id"), it.getString("name"), it.getString("ownerId"),
                (0 until members.length()).map { i -> members.getString(i) }, it.getDouble("createdAt"),
                if (it.has("expiresAt")) it.getDouble("expiresAt") else null, people, it.optBoolean("hasLink"))
        }
        return SocialState(friends, groups)
    }

    private fun JSONArray.objects(): List<JSONObject> = (0 until length()).map { getJSONObject(it) }

    private fun enc(s: String) = java.net.URLEncoder.encode(s, "UTF-8").replace("+", "%20")

    /** A JSON body to [path]: the HTTP status, 0 when there was no answer (offline, timeout), 401 without a session. */
    suspend fun post(path: String, body: String, method: String = "POST"): Int {
        val t = token ?: return 401
        val (status, reply) = raw(method, path, body, t) ?: return 0
        if (status == 401) sessionLost(t, reply)
        return status
    }

    /** Diagnostic logs: sent with the session when there is one, without before sign-in. True once stored. */
    suspend fun postLogs(body: String): Boolean = raw("POST", "/api/logs", body, token)?.first in 200..299

    /** Lift waits measured from my track. True once stored. */
    suspend fun postQueues(body: String): Boolean = token?.let { raw("POST", "/api/queues", body, it)?.first in 200..299 } ?: false

    /** My pace ([app.pistio.core.routing.PaceSync.body]); the answer is the median skier. Null when it didn't get through. */
    suspend fun postPace(body: String): String? = token?.let { raw("POST", "/api/pace", body, it) }?.takeIf { it.first in 200..299 }?.second

    /**
     * Live waits at [area] (GET /api/queues): the HTTP status and the raw JSON. Status 0 when there was
     * no answer (offline, timeout); null without a session.
     */
    suspend fun liveQueues(area: String): Pair<Int, String>? = token?.let { t ->
        val r = raw("GET", "/api/queues?area=${enc(area)}", null, t) ?: return@let 0 to ""
        if (r.first == 401) sessionLost(t, r.second)
        r
    }

    // Backup of ski days (server/backup.js). Statuses: the server's, 0 when there was no answer, 401 without a session.

    suspend fun backupListing(): Pair<Int, String?> = bytes("GET", "/api/backup").let { (s, b) -> s to b?.decodeToString() }

    suspend fun backupPut(id: String, rev: String, body: ByteArray): Int = bytes("PUT", backupPath(id, rev), body).first

    suspend fun backupGet(id: String, rev: String): Pair<Int, ByteArray?> = bytes("GET", backupPath(id, rev))

    suspend fun backupDelete(id: String, rev: String): Int = bytes("DELETE", backupPath(id, rev)).first

    private fun backupPath(id: String, rev: String) = "/api/backup/days/${enc(id)}/${enc(rev)}"

    /** The answer's bytes only with a 2xx. */
    private suspend fun bytes(method: String, path: String, body: ByteArray? = null): Pair<Int, ByteArray?> {
        val t = token ?: return 401 to null
        if (Connectivity.forcedOffline) return 0 to null
        var refused: String? = null
        val r = withContext(Dispatchers.IO) {
            runCatching {
                val c = URL(BASE + path).openConnection() as HttpURLConnection
                try {
                    c.requestMethod = method
                    c.connectTimeout = 10_000; c.readTimeout = 60_000
                    c.setRequestProperty("Authorization", "Bearer $t")
                    if (body != null) {
                        c.doOutput = true
                        c.setFixedLengthStreamingMode(body.size)
                        if (!app.pistio.android.BuildConfig.DEBUG && !app.pistio.android.BuildConfig.TEST_HOOKS)
                            c.setRequestProperty("X-Pistio-Badges", "1")
                        c.setRequestProperty("Content-Type", "application/octet-stream")
                        c.outputStream.use { it.write(body) }
                    }
                    val code = c.responseCode
                    if (code == 401) refused = c.errorStream?.bufferedReader()?.use { it.readText() }
                    code to (if (code in 200..299) c.inputStream.use { it.readBytes() } else null)
                } finally { c.disconnect() }
            }.getOrDefault(0 to null)
        }
        if (r.first == 401) sessionLost(t, refused)
        return r
    }

    private suspend fun raw(method: String, path: String, body: String?, auth: String?): Pair<Int, String>? = withContext(Dispatchers.IO) {
        if (Connectivity.forcedOffline) return@withContext null
        runCatching {
            val c = URL(BASE + path).openConnection() as HttpURLConnection
            try {
                c.requestMethod = method
                c.connectTimeout = 10_000; c.readTimeout = 15_000
                c.setRequestProperty("Accept", "application/json")
                if (auth != null) c.setRequestProperty("Authorization", "Bearer $auth")
                if (body != null) {
                    c.doOutput = true
                    c.setRequestProperty("Content-Type", "application/json")
                    c.outputStream.use { it.write(body.toByteArray()) }
                }
                val code = c.responseCode
                code to ((if (code < 400) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText() }.orEmpty())
            } finally { c.disconnect() }
        }.getOrNull()
    }

    private suspend fun call(method: String, path: String, body: JSONObject? = null, auth: Boolean = true, timeoutMs: Int = 15_000): JSONObject {
        val t = token
        val json = withContext(Dispatchers.IO) {
            if (auth && t == null) throw Error(401, "no_session")
            if (Connectivity.forcedOffline) throw java.io.IOException("offline (debug.pistio.offline)")
            val c = URL(BASE + path).openConnection() as HttpURLConnection
            try {
                c.requestMethod = method
                c.connectTimeout = 10_000
                c.readTimeout = timeoutMs
                c.setRequestProperty("Accept", "application/json")
                if (auth) c.setRequestProperty("Authorization", "Bearer $t")
                if (body != null) {
                    c.doOutput = true
                    c.setRequestProperty("Content-Type", "application/json")
                    c.outputStream.use { it.write(body.toString().toByteArray()) }
                }
                val code = try { c.responseCode } catch (e: java.io.IOException) {
                    report(method, path, 0, e.javaClass.simpleName); throw e
                }
                val text = (if (code < 400) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
                val json = runCatching { JSONObject(text) }.getOrDefault(JSONObject())
                if (code == 401 && auth) sessionLost(t, text)
                if (code >= 400) {
                    val err = json.optString("error", "http_$code")
                    report(method, path, code, err)
                    throw Error(code, err)
                }
                json
            } finally {
                c.disconnect()
            }
        }
        // Signed out while it was on its way: the answer is about an account that's no longer on this phone.
        if (auth && token != t) throw Error(401, SignOut.SIGNED_OUT)
        return json
    }

    /** A failed call, as a Diag error with a short code (the path without its query; once per path and status in 10 minutes). */
    private val reported = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private fun report(method: String, path: String, status: Int, code: String) {
        val p = path.substringBefore('?')
        val key = "$method $p $status"
        val now = System.currentTimeMillis()
        if ((reported[key] ?: 0L) > now - 10 * 60_000) return
        reported[key] = now
        app.pistio.android.Diag.log("server", "call_failed", mapOf("method" to method, "path" to p, "status" to status, "code" to code.take(40)),
            if (status == 0) "warn" else "error")
    }

    /** [used]: the token the failed call went out with; a late answer about an older one changes nothing. */
    private fun sessionLost(used: String?, reply: String?) {
        if (used == null || token != used) return
        token = null
        val code = reply?.let { runCatching { JSONObject(it).optString("error") }.getOrNull() }
        // While the account is being deleted, a new session would only bring it back.
        if (!deletingAccount) onSessionLost?.invoke(code == SignOut.SIGNED_OUT)
    }

    companion object {
        /**
         * The HTTP status behind a failed call: the server's, 0 when there was no answer at all (timeout,
         * offline, DNS), -1 for anything else (a bug on our side, a reply we couldn't read).
         */
        fun status(t: Throwable): Int = when (t) {
            is Error -> t.status
            is java.io.IOException -> 0
            else -> -1
        }

        /** Same host as the website and the invite links. */
        const val BASE = "https://pistioapp.com"
    }
}
