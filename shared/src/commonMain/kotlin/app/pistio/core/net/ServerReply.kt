package app.pistio.core.net

import app.pistio.core.Coordinate
import app.pistio.core.activity.ActivityKind
import app.pistio.core.social.FriendLive
import app.pistio.core.social.HeadingTo
import app.pistio.core.social.Invite
import app.pistio.core.social.SocialGraph
import app.pistio.core.PistioJson
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull

/** A new session, from any way of signing in. */
data class SignedIn(
    val token: String,
    /** My id and name on the server. */
    val id: String?,
    val name: String?,
    /** The name friends already know this account by; null for a new account. */
    val knownName: String?,
)

/** My picture as friends see it (an https URL or a /api/photos path), and whether I uploaded it. */
data class MyPicture(val picture: String?, val custom: Boolean)

/** Someone who shook their phone at the same moment nearby. */
@Serializable
data class ShakePerson(val id: String, val name: String = "", val picture: String? = null)

/** The Founding Skier badge and how far I am (server/founders.js). */
@Serializable
data class FounderBadge(
    val kind: String, val title: String, val days: Int, val requiredDays: Int, val activated: Int, val requiredFriends: Int,
    val remaining: Int, val badge: Int? = null, val earnedOn: String? = null,
) {
    companion object {
        const val KIND = "founding_skier"

        /** An earned one, for the screen tour. */
        fun demo() = FounderBadge(KIND, "Founding Skier", 3, 3, 2, 2, 900, 42, "2026-12-20")
    }
}

/** The newest build on a channel. */
@Serializable
data class LatestBuild(val version: String, val build: Int, val url: String)

/** Where a friend is, as the server last heard. */
@Serializable
data class FriendSpot(
    val id: String,
    val name: String,
    private val lat: Double? = null,
    private val lon: Double? = null,
    private val activity: String? = null,
    val way: String? = null,
    val battery: Int? = null,
    val charging: Boolean? = null,
    private val paused: Boolean = false,
    /** Recording a day right now (null from an older server). */
    val skiing: Boolean? = null,
    /** When the fix was taken (epoch s). */
    val updatedAt: Double,
    /** When their phone was last in touch (epoch s), if that's after the fix: a phone on a hut's table. */
    val seenAt: Double? = null,
    /** Where they're navigating to, with their ETA. */
    private val heading: JsonObject? = null,
    /** Standing on the same spot since (epoch s), null while moving. */
    val stillSince: Double? = null,
    /** A friend, or only in a group with me (shown in group mode only). */
    private val friend: Boolean = true,
) {
    val position: Coordinate? get() = if (lat != null && lon != null) Coordinate(lat, lon) else null
    val kind: ActivityKind get() = ActivityKind.entries.firstOrNull { it.name == activity } ?: ActivityKind.STOPPED
    /** They turned sharing off, or the server has no place for them. */
    val sharingPaused: Boolean get() = paused || position == null
    val isFriend: Boolean get() = friend

    /** Where they're going, while that still means something at [now]. */
    fun headingAt(now: Double): HeadingTo? =
        HeadingTo.decode(heading?.toString())?.takeIf { FriendLive.headingCurrent(it, updatedAt, now) }
}

/**
 * The server's answers to [ServerApi]'s calls. What a phone can't go on without throws when the answer doesn't have it;
 * the rest is null or empty.
 */
object ServerReply {
    private val json = Json { ignoreUnknownKeys = true; coerceInputValues = true }

    private fun obj(s: String): JsonObject? = runCatching { json.parseToJsonElement(s) as? JsonObject }.getOrNull()
    private fun JsonObject.text(key: String): String? = (get(key) as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotEmpty() }
    private fun JsonObject.yes(key: String): Boolean = (get(key) as? JsonPrimitive)?.booleanOrNull == true
    private fun JsonObject.of(key: String): JsonObject? = get(key) as? JsonObject

    /** What can be read of a list; one broken entry doesn't take the rest with it. */
    private fun <T> JsonObject.list(key: String, of: KSerializer<T>): List<T> =
        (get(key) as? JsonArray).orEmpty().mapNotNull { runCatching { json.decodeFromJsonElement(of, it) }.getOrNull() }

    /** The server's short code for what went wrong ("bad_credentials"), or null. */
    fun error(s: String): String? = obj(s)?.text("error")

    /** `{ ok: true }`: it was the server that answered, not a Wi-Fi login page. */
    fun ok(s: String): Boolean = obj(s)?.yes("ok") == true

    /** Null when there's no session in it. */
    fun signedIn(s: String): SignedIn? {
        val o = obj(s) ?: return null
        val user = o.of("user")
        val name = user?.text("name")
        return SignedIn(o.text("token") ?: return null, user?.text("id"), name, name?.takeIf { it.isNotBlank() && user.yes("known") })
    }

    /** Friends and groups. An answer without them must never read as "no friends". */
    @Throws(Exception::class)
    fun social(s: String): SocialGraph {
        val o = obj(s)
        require(o?.get("friends") is JsonArray && o["groups"] is JsonArray) { "no friends in the answer" }
        return PistioJson.decodeServerSocial(s)
    }

    /** Friends and groups once we both confirmed; null when they didn't. */
    @Throws(Exception::class)
    fun pickedShake(s: String): SocialGraph? = if (obj(s)?.yes("matched") == true) social(s) else null

    fun shakePeople(s: String): List<ShakePerson> = obj(s)?.list("people", ShakePerson.serializer()).orEmpty()

    @Throws(Exception::class)
    fun founderBadge(s: String): FounderBadge = obj(s)?.list("badges", FounderBadge.serializer()).orEmpty().first { it.kind == FounderBadge.KIND }

    @Throws(Exception::class)
    fun groupLink(s: String, groupId: String, now: Double): Invite {
        val o = requireNotNull(obj(s)?.of("invite")) { "no invite in the answer" }
        fun number(key: String) = (o[key] as? JsonPrimitive)?.contentOrNull?.toDoubleOrNull()
        return Invite(requireNotNull(o.text("id")), requireNotNull(o.text("fromId")), o.text("fromName").orEmpty(), groupId, o.text("groupName"),
            createdAt = number("createdAt") ?: now, expiresAt = requireNotNull(number("expiresAt")), link = true)
    }

    /** Friends at the same ski area. Throws when the answer isn't one, so nobody disappears from the map over it. */
    @Throws(Exception::class)
    fun locations(s: String): List<FriendSpot> {
        val o = obj(s)
        require(o?.get("friends") is JsonArray) { "no friends in the answer" }
        return o!!.list("friends", FriendSpot.serializer())
    }

    fun me(s: String): MyPicture = MyPicture(picture(s), obj(s)?.yes("customPhoto") == true)
    fun picture(s: String): String? = obj(s)?.text("picture")
    fun country(s: String): String? = obj(s)?.text("country")
    fun latestBuild(s: String): LatestBuild? = runCatching { json.decodeFromString(LatestBuild.serializer(), s) }.getOrNull()?.takeIf { it.url.isNotEmpty() }
}

/**
 * Failed calls for the diagnostic log ("server", "call_failed"): once per call and status in ten minutes, so a phone
 * without signal doesn't fill it. Not thread-safe.
 */
class FailedCalls {
    class Line(val method: String, val path: String, val status: Int, val code: String, val level: String)

    private val last = HashMap<String, Double>()

    /** What to log, or null when it was logged a moment ago. [status] 0: no answer. */
    fun failed(call: ServerCall, status: Int, code: String, now: Double): Line? {
        val key = "${call.method} ${call.shape} $status"
        if ((last[key] ?: 0.0) > now - EVERY_S) return null
        last[key] = now
        return Line(call.method, call.shape, status, code.take(40), if (status >= 500) "error" else "warn")
    }

    private companion object { const val EVERY_S = 600.0 }
}
