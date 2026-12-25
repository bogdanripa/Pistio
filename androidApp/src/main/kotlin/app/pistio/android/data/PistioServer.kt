package app.pistio.android.data

import android.content.Context
import app.pistio.core.Coordinate
import app.pistio.core.PistioJson
import app.pistio.core.account.AccountDeletion
import app.pistio.core.account.PendingSignOut
import app.pistio.core.account.SignOut
import app.pistio.core.net.FailedCalls
import app.pistio.core.net.FounderBadge
import app.pistio.core.net.FriendSpot
import app.pistio.core.net.MyPicture
import app.pistio.core.net.ServerApi
import app.pistio.core.net.ServerCall
import app.pistio.core.net.ServerReply
import app.pistio.core.net.ShakePerson
import app.pistio.core.net.SignedIn
import app.pistio.core.social.Invite
import app.pistio.core.social.SocialGraph
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL

/**
 * The Pistio friends server (server/ in the repo, on the same host as the website). It turns an
 * opened invite into a friendship on both phones and passes live locations between friends. What each call says and how
 * its answer reads is shared with the iPhone ([ServerApi], [ServerReply]); here are the calls themselves and the session.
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

    /** Signs in with [call] and keeps the session, or fails with [Error] or an IO error. */
    private suspend fun openSession(call: ServerCall): SignedIn {
        sendSignOuts()
        val s = ServerReply.signedIn(ask(call)) ?: throw Error(0, "bad_response")
        knownName = s.knownName
        token = s.token
        signedOutElsewhere = false
        return s
    }

    suspend fun signIn(idToken: String, name: String?): Boolean =
        runCatching { openSession(ServerApi.signIn(idToken, name)); true }.getOrDefault(false)

    /** Store reviewer sign-in (Play reviewers can't use Google). Returns the server's user id and name. */
    suspend fun signInReview(email: String, password: String): Pair<String, String> =
        openSession(ServerApi.signInReview(email, password)).let { (it.id ?: throw Error(0, "bad_response")) to (it.name ?: "Play Reviewer") }

    /** The build Mac's test accounts. Debug builds only (the caller checks); the key comes from the Mac, never from the repo. */
    suspend fun signInTest(key: String, slot: String): Pair<String, String> =
        openSession(ServerApi.signInTest(key, slot)).let { (it.id ?: throw Error(0, "bad_response")) to (it.name ?: "Test") }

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
        val (status, reply) = send(ServerApi.endSession(push, everywhere), t) ?: return 0
        // A success that isn't the server's (a Wi-Fi login page) signed nothing out.
        if (status == 200 && !ServerReply.ok(reply)) return -1
        return status
    }

    suspend fun setName(name: String) { ask(ServerApi.setName(name)) }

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
        AccountDeletion.result(200, ServerReply.ok(ask(ServerApi.deleteAccount())))
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: Exception) {
        AccountDeletion.result(status(e), ok = false)
    }

    suspend fun founderBadge(): FounderBadge =
        if (DemoSwitch.demoBadge) FounderBadge.demo() else ServerReply.founderBadge(ask(ServerApi.badges()))

    suspend fun prepareBadgeShare(i: Invite) {
        if (DemoSwitch.demoBadge) return
        registerInvite(i)
        ask(ServerApi.shareBadge(i.id))
    }

    // Friends and friend requests

    suspend fun registerInvite(i: Invite) { ask(ServerApi.registerInvite(i)) }

    /** Friends and groups as the server knows them (a graph with no sent invites). */
    suspend fun accept(inviteId: String): SocialGraph = ServerReply.social(ask(ServerApi.acceptInvite(inviteId)))

    suspend fun social(): SocialGraph = ServerReply.social(ask(ServerApi.social(chat = false)))

    /** Friends, groups, friend requests and messages in one call, as it came. */
    suspend fun socialSync(): String = ask(ServerApi.social(chat = true))

    suspend fun messageReceipts(chat: String): String = ask(ServerApi.messageReceipts(chat))

    suspend fun nearbyPeople(query: String): List<app.pistio.core.social.NearbyPerson> =
        PistioJson.decodeNearbyPeople(ask(ServerApi.nearbyPeople(query)))

    /** A request to someone from the list ([toId]) or by exact sign-in email. Returns the reply and its raw JSON. */
    suspend fun sendFriendRequest(toId: String?, email: String?): Pair<app.pistio.core.social.SendRequestReply, String> {
        val raw = ask(ServerApi.sendFriendRequest(toId, email))
        return PistioJson.decodeSendRequest(raw) to raw
    }

    /** The raw reply carries friends, groups and the requests left. */
    suspend fun answerFriendRequest(id: String, accept: Boolean): String = ask(ServerApi.answerFriendRequest(id, accept))

    suspend fun seenAcceptedRequest(id: String): String = ask(ServerApi.seenAcceptedRequest(id))

    suspend fun cancelFriendRequest(id: String): String = ask(ServerApi.cancelFriendRequest(id))

    suspend fun putPushToken(token: String, lang: String, build: Int, channel: String?) {
        ask(ServerApi.putPushToken(token, "android", null, lang, build, channel, receipts = false, tz = java.util.TimeZone.getDefault().id))
        synchronized(signOutsLock) { if (signOuts.isNotEmpty()) signOuts = SignOut.keepPush(signOuts) }
    }

    suspend fun deletePushToken(token: String) { runCatching { ask(ServerApi.deletePushToken(token)) } }

    suspend fun removeFriend(id: String) { ask(ServerApi.removeFriend(id)) }

    /** The raw reply lists who I blocked. */
    suspend fun block(userId: String): String = ask(ServerApi.block(userId))

    suspend fun unblock(userId: String): String = ask(ServerApi.unblock(userId))

    suspend fun reportMessages(id: String, userId: String) { ask(ServerApi.reportMessages(id, userId)) }

    // Groups

    suspend fun createGroup(id: String, name: String, memberIds: List<String>): SocialGraph =
        ServerReply.social(ask(ServerApi.createGroup(id, name, memberIds)))

    suspend fun addGroupMembers(groupId: String, memberIds: List<String>): SocialGraph =
        ServerReply.social(ask(ServerApi.addGroupMembers(groupId, memberIds)))

    suspend fun removeGroupMember(groupId: String, userId: String): SocialGraph =
        ServerReply.social(ask(ServerApi.removeGroupMember(groupId, userId)))

    suspend fun renameGroup(groupId: String, name: String): SocialGraph = ServerReply.social(ask(ServerApi.renameGroup(groupId, name)))

    suspend fun leaveGroup(id: String) { ask(ServerApi.leaveGroup(id)) }

    suspend fun groupLink(groupId: String, reset: Boolean = false): Invite =
        ServerReply.groupLink(ask(ServerApi.groupLink(groupId, reset)), groupId, app.pistio.core.Time.now())

    suspend fun turnOffGroupLink(groupId: String) { ask(ServerApi.turnOffGroupLink(groupId)) }

    // The ski area: slope reports, conditions, webcams

    suspend fun wayReports(area: String, vote: app.pistio.core.community.WayVote?): String = ask(ServerApi.wayReports(area, vote))

    suspend fun conditions(q: app.pistio.core.conditions.ConditionsAsk): app.pistio.core.conditions.ResortConditions =
        PistioJson.decodeConditions(ask(ServerApi.conditions(q))) ?: throw Error(0, "bad_reply")

    suspend fun reportCondition(kind: app.pistio.core.conditions.ReportKind) { ask(ServerApi.reportCondition(kind)) }

    suspend fun suggestWebcam(name: String, at: Coordinate, url: String, isImage: Boolean) {
        ask(ServerApi.suggestWebcam(name, at, url, isImage))
    }

    suspend fun reportWebcam(id: String, problem: app.pistio.core.conditions.WebcamProblem) { ask(ServerApi.reportWebcam(id, problem)) }

    // Events

    suspend fun events(): String = ask(ServerApi.events())
    suspend fun event(slug: String): String = ask(ServerApi.event(slug))
    suspend fun savedEvents(): String = ask(ServerApi.savedEvents())
    suspend fun reportEventMessage(id: String) { ask(ServerApi.reportEventMessage(id)) }
    suspend fun saveEvent(id: String, on: Boolean, friends: Boolean) { ask(ServerApi.saveEvent(id, on, friends)) }
    suspend fun sawEvents(ids: List<String>) { ask(ServerApi.sawEvents(ids)) }
    suspend fun homeCountry(): String? = ServerReply.country(ask(ServerApi.homeCountry()))
    suspend fun setHomeCountry(code: String?) { ask(ServerApi.setHomeCountry(code)) }
    suspend fun connectionCountry(): String? = runCatching { ServerReply.country(ask(ServerApi.connectionCountry())) }.getOrNull()

    // Notifications

    suspend fun notificationPrefs(): app.pistio.core.notify.NotifyPrefs =
        PistioJson.decodeNotificationPrefs(ask(ServerApi.notificationPrefs())) ?: throw Error(0, "bad_reply")

    suspend fun setNotificationPref(key: String, on: Boolean): app.pistio.core.notify.NotifyPrefs =
        PistioJson.decodeNotificationPrefs(ask(ServerApi.setNotificationPref(key, on))) ?: throw Error(0, "bad_reply")

    suspend fun putStay(token: String, area: app.pistio.core.map.ResortInfo, top: app.pistio.core.presence.StayPoint, tz: String,
                        monitored: Boolean, seenAt: Double) {
        ask(ServerApi.putStay(token, area, top, tz, monitored, seenAt))
    }

    suspend fun deleteStay(token: String) { ask(ServerApi.deleteStay(token)) }

    suspend fun arrival(area: String, at: Coordinate): List<app.pistio.core.notify.ArrivalFriend> =
        PistioJson.decodeArrival(ask(ServerApi.arrival(area, at)))

    // Live locations and shared rides (never called with a local, debug share)

    /**
     * Friends at the same ski area as me. [here]: where I am now and which ski area, for before my day starts.
     * [live]: also my sign of life for them (LiveFriends.checksIn).
     */
    suspend fun locations(here: Pair<Coordinate, String?>? = null, live: Boolean = false): List<FriendSpot> =
        ServerReply.locations(ask(ServerApi.locations(here?.first, here?.second, live)))

    suspend fun createShare(d: app.pistio.core.social.ShareDestination, area: String?): app.pistio.core.social.RideShare =
        PistioJson.decodeRideShare(ask(ServerApi.createShare(d, area)))

    suspend fun shares(): app.pistio.core.social.RideSharesReply = PistioJson.decodeRideShares(ask(ServerApi.shares()))

    suspend fun followShare(id: String): app.pistio.core.social.RideShare = PistioJson.decodeRideShare(ask(ServerApi.followShare(id)))

    suspend fun unfollowShare(id: String) { ask(ServerApi.unfollowShare(id)) }

    suspend fun endShare(id: String) { ask(ServerApi.endShare(id)) }

    // My picture

    suspend fun me(): MyPicture = ServerReply.me(ask(ServerApi.me()))

    /** Uploads my own photo (JPEG, ≤400 KB) instead of Google's; returns the new picture. */
    suspend fun uploadPhoto(jpeg: ByteArray): String? =
        ServerReply.picture(ask(ServerApi.uploadPhoto(android.util.Base64.encodeToString(jpeg, android.util.Base64.NO_WRAP))))

    /** Back to the Google photo; returns it (null if there's none). */
    suspend fun deletePhoto(): String? = ServerReply.picture(ask(ServerApi.deletePhoto()))

    // Shake to add a friend

    /** I shook my phone: who else is shaking nearby (iPhone or Android). Waits up to 15 s. */
    suspend fun shake(lat: Double?, lon: Double?, accuracy: Double?): List<ShakePerson> {
        app.pistio.android.Diag.log("shake", "shake", mapOf("accuracy" to accuracy))
        return ServerReply.shakePeople(ask(ServerApi.shake(lat, lon, accuracy)))
    }

    /** I confirmed them: friends (the new graph) once they confirm me too within ~30 s, else null. */
    suspend fun pickShake(id: String): SocialGraph? = ServerReply.pickedShake(ask(ServerApi.pickShake(id)))

    /** A JSON body to [path]: the HTTP status, 0 when there was no answer (offline, timeout), 401 without a session. */
    suspend fun post(path: String, body: String, method: String = "POST"): Int {
        val t = token ?: return 401
        val (status, reply) = send(ServerCall(method, path, body), t) ?: return 0
        if (status == 401) sessionLost(t, reply)
        return status
    }

    /** Diagnostic logs: sent with the session when there is one, without before sign-in. True once stored. */
    suspend fun postLogs(body: String): Boolean = send(ServerCall("POST", "/api/logs", body), token)?.first in 200..299

    /** Lift waits measured from my track. True once stored. */
    suspend fun postQueues(body: String): Boolean = token?.let { send(ServerCall("POST", "/api/queues", body), it)?.first in 200..299 } ?: false

    /** My pace ([app.pistio.core.routing.PaceSync.body]); the answer is the median skier. Null when it didn't get through. */
    suspend fun postPace(body: String): String? = token?.let { send(ServerCall("POST", "/api/pace", body), it) }?.takeIf { it.first in 200..299 }?.second

    /**
     * Live waits at [area] (GET /api/queues): the HTTP status and the raw JSON. Status 0 when there was
     * no answer (offline, timeout); null without a session.
     */
    suspend fun liveQueues(area: String): Pair<Int, String>? = token?.let { t ->
        val r = send(ServerApi.liveQueues(area), t) ?: return@let 0 to ""
        if (r.first == 401) sessionLost(t, r.second)
        r
    }

    /** What the resort says is open at [area] ([ServerApi.liveBoard]). Statuses as in [liveQueues]. */
    suspend fun liveBoard(area: String, here: Boolean): Pair<Int, String>? = token?.let { t ->
        val r = send(ServerApi.liveBoard(area, here), t) ?: return@let 0 to ""
        if (r.first == 401) sessionLost(t, r.second)
        r
    }

    // Backup of ski days (server/backup.js). Statuses: the server's, 0 when there was no answer, 401 without a session.

    suspend fun backupListing(): Pair<Int, String?> = bytes("GET", "/api/backup").let { (s, b) -> s to b?.decodeToString() }

    suspend fun backupPut(id: String, rev: String, body: ByteArray): Int = bytes("PUT", ServerApi.backupPath(id, rev), body).first

    suspend fun backupGet(id: String, rev: String): Pair<Int, ByteArray?> = bytes("GET", ServerApi.backupPath(id, rev))

    suspend fun backupDelete(id: String, rev: String): Int = bytes("DELETE", ServerApi.backupPath(id, rev)).first

    /** The answer's bytes only with a 2xx. */
    private suspend fun bytes(method: String, path: String, body: ByteArray? = null): Pair<Int, ByteArray?> {
        val t = token ?: return 401 to null
        if (Connectivity.forcedOffline || DemoSwitch.reel) return 0 to null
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

    /** The newest build on [channel], or null. No sign-in needed. */
    suspend fun latestBuild(channel: String): app.pistio.core.net.LatestBuild? =
        send(ServerApi.latestBuild(channel), null)?.takeIf { it.first == 200 }?.let { ServerReply.latestBuild(it.second) }

    /** The HTTP status and the answer; null when there was none. */
    private suspend fun send(call: ServerCall, auth: String?): Pair<Int, String>? =
        try { exchange(call, auth) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { null }

    /** One call, as it is. Throws an IOException without an answer. */
    private suspend fun exchange(call: ServerCall, auth: String?): Pair<Int, String> = withContext(Dispatchers.IO) {
        if (Connectivity.forcedOffline) throw java.io.IOException("offline (debug.pistio.offline)")
        if (DemoSwitch.reel) throw java.io.IOException("a made-up day (debug.pistio.reel)")
        val c = URL(BASE + call.path).openConnection() as HttpURLConnection
        try {
            c.requestMethod = call.method
            c.connectTimeout = 10_000
            c.readTimeout = call.timeoutS * 1000
            c.setRequestProperty("Accept", "application/json")
            if (auth != null) c.setRequestProperty("Authorization", "Bearer $auth")
            call.body?.let { body ->
                c.doOutput = true
                c.setRequestProperty("Content-Type", "application/json")
                c.outputStream.use { it.write(body.toByteArray()) }
            }
            val code = c.responseCode
            code to ((if (code < 400) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText() }.orEmpty())
        } finally {
            c.disconnect()
        }
    }

    /** The answer to [call]; fails with [Error] when the server refuses it and with an IO error when there's none. */
    private suspend fun ask(call: ServerCall): String {
        val t = if (call.auth) token ?: throw Error(401, "no_session") else null
        val (status, reply) = try { exchange(call, t) } catch (e: java.io.IOException) {
            if (!Connectivity.forcedOffline) report(call, 0, e.javaClass.simpleName)
            throw e
        }
        if (status == 401) sessionLost(t, reply)
        if (status >= 400) {
            val code = ServerReply.error(reply) ?: "http_$status"
            report(call, status, code)
            throw Error(status, code)
        }
        // Signed out while it was on its way: the answer is about an account that's no longer on this phone.
        if (call.auth && token != t) throw Error(401, SignOut.SIGNED_OUT)
        return reply
    }

    private val failedCalls = FailedCalls()
    private fun report(call: ServerCall, status: Int, code: String) {
        val l = synchronized(failedCalls) { failedCalls.failed(call, status, code, app.pistio.core.Time.now()) } ?: return
        app.pistio.android.Diag.log("server", "call_failed", mapOf("method" to l.method, "path" to l.path, "status" to l.status, "code" to l.code), l.level)
    }

    /** [used]: the token the failed call went out with; a late answer about an older one changes nothing. */
    private fun sessionLost(used: String?, reply: String?) {
        if (used == null || token != used) return
        token = null
        val code = reply?.let(ServerReply::error)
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
