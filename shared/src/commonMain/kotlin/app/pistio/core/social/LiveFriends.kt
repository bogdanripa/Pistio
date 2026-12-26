package app.pistio.core.social

import app.pistio.core.TrackPoint
import app.pistio.core.activity.ActivityKind
import app.pistio.core.net.Backoff
import kotlinx.datetime.Instant
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime

/**
 * Live positions, mine and my friends': what goes to the server and when, and when to ask it. The same for both
 * phones; they do the network calls, read the battery and show the result. Built for no signal on the slopes and for
 * the battery:
 *
 * - My position goes through a [LiveChannel]: at most every 30 s while moving, every 5 min standing still. Offline,
 *   only the latest fix waits, and it goes (with the time it was taken) as soon as the connection is back.
 * - Friends' positions come down every 15 s while the app is on screen, every minute while recording in the pocket,
 *   every 2 minutes otherwise, and not at all offline. When the server is down, polls back off (15 s doubling to
 *   10 min, with jitter) and the failure is logged once per streak.
 * - Nobody to share with (no friend, no group with someone else in it): neither happens. One position goes per ski
 *   day ([DayPosition]). A first friend turns both on by themselves.
 * - My position is only ever sent from inside a ski area. When I leave it, or turn sharing off, the server is told.
 *
 * One request to the server at a time ([next], then [answered]), so an old position can't arrive after "I've left".
 * [save] gets what to keep across launches: the last ski day whose position went, and whether the server has one of
 * mine. Times are epoch seconds. Not thread-safe: main thread only.
 */
class LiveFriends(sentDay: String?, placed: Boolean, private val save: (sentDay: String?, placed: Boolean) -> Unit) {

    /** What the phone knows now. */
    data class Now(
        val time: Double,
        val online: Boolean,
        /** There's a session, and it's not a guest's. */
        val signedIn: Boolean,
        /** "Share my live location" is on. */
        val sharing: Boolean,
        /** Someone could see me: [LiveSharing.hasAudience]. */
        val audience: Boolean,
        val recording: Boolean,
        /** The app is on screen. */
        val foreground: Boolean,
        /** When today's recording started, null when not recording a real day. */
        val dayStart: Double?,
    )

    enum class Kind { LIVE, DAY, AWAY, PAUSE }

    /** PUT [body] to /api/location, then [answered]. */
    class Send internal constructor(val kind: Kind, val body: String, internal val fix: LiveFix? = null)

    /** A line for the diagnostic log, category "friends". */
    data class Log(val event: String, val data: Map<String, Any> = emptyMap(), val level: String = "info")

    /** What to do on a tick of the loop. */
    data class Round(
        /** Ask for friends' positions. */
        val poll: Boolean,
        /** A first friend just showed up: [publish] my last fix again, I may be standing still. */
        val again: Boolean,
        /** Look for a first friend. */
        val checkFriends: Boolean,
    )

    private val channel = LiveChannel()
    private val day = DayPosition(sentDay)
    /** Of the polls for friends' positions. */
    val backoff = Backoff(baseS = 15.0, maxS = 600.0)

    private var placed = placed
        set(v) { if (v != field) { field = v; save(day.sentDay, v) } }

    /** My last fix, wherever it was. */
    var lastPoint: TrackPoint? = null
        private set
    var lastActivity: ActivityKind = ActivityKind.STOPPED
        private set

    private var sending: Send? = null
    private var left = false
    private var awayTriedAt = 0.0
    private var pauseSent = false
    private var pauseTriedAt = 0.0
    private var hadAudience = false
    private var friendCheckAt = 0.0
    private var pollAt = 0.0
    /** The break I'm on: my last fix before it, my last check-in, how many, and the longest silence between two. */
    private var breakFrom: Double? = null
    private var seenAt = 0.0
    private var checkIns = 0
    private var longestGap = 0.0

    // ---------------------------------------------------------------- mine

    /**
     * A new fix of mine. [inArea]: it's inside a ski area. [fix] builds what friends see, only when it's wanted.
     * Then send what [next] says.
     */
    fun publish(point: TrackPoint, activity: ActivityKind, inArea: Boolean, now: Now, fix: () -> LiveFix) {
        if (!now.signedIn || !now.sharing) return
        lastPoint = point
        lastActivity = activity
        if (!inArea) {
            if ((point.horizontalAccuracy ?: 0.0) <= LiveSharing.LEFT_ACCURACY_M) { left = true; channel.clear() }
            return
        }
        left = false
        if (now.audience) { channel.offer(fix()); return }
        channel.clear()
        if (now.dayStart != null) {
            val today = localDay(point.time)
            if (day.wants(today)) day.offer(fix(), today)
        }
    }

    /** What to send now, or null: nothing new, too soon, offline, backing off, or something is on its way. */
    fun next(now: Now): Send? {
        if (sending != null || !now.signedIn || !now.online) return null
        val s = when {
            // Friends see "location paused" instead of a stale dot.
            !now.sharing -> {
                channel.clear()
                day.clear()
                if (pauseSent || now.time - pauseTriedAt < PAUSE_RETRY_S) return null
                pauseTriedAt = now.time
                Send(Kind.PAUSE, PAUSED_BODY)
            }
            left && placed -> {
                // A server that can't answer is asked again a minute later, not with every fix.
                if (now.time - awayTriedAt < AWAY_RETRY_S) return null
                awayTriedAt = now.time
                Send(Kind.AWAY, DayPosition.AWAY_BODY)
            }
            else -> {
                pauseSent = false
                day.next(now.time, true)?.let { Send(Kind.DAY, LiveChannel.body(it), it) }
                    ?: (if (now.audience) channel.next(now.time, true) else null)?.let { Send(Kind.LIVE, LiveChannel.body(it), it) }
            }
        }
        sending = s
        return s
    }

    /** The server answered [status] (0: no answer) to [send]. What to log, if anything. After a success, ask [next] again. */
    fun answered(send: Send, status: Int, time: Double): Log? {
        sending = null
        val ok = status in 200..299
        return when (send.kind) {
            Kind.PAUSE -> { if (ok) pauseSent = true; null }
            Kind.AWAY -> {
                if (!ok) return null
                placed = false
                Log("location_left_area")
            }
            Kind.DAY -> {
                if (!day.done(status, time)) return null
                placed = true
                save(day.sentDay, true)
                Log("day_position_sent")
            }
            Kind.LIVE -> {
                val fix = send.fix ?: return null
                if (ok) {
                    channel.sent(fix, time)
                    placed = true
                    val late = time - fix.at
                    if (late > LATE_S) Log("location_flushed_late", mapOf("lateS" to late.toInt())) else null
                } else if (channel.failed(fix, status, time)) {
                    Log("location_send_failed", mapOf("status" to status), if (status == 0) "debug" else "warn")
                } else null
            }
        }
    }

    /**
     * Before "How is it?": the server takes a report only from where I'm skiing now, which it doesn't know when nobody
     * sees me live. Then [lastPoint] goes for this report, if it's in a ski area; say so with [reported].
     */
    fun wantsReport(now: Now): Boolean =
        now.signedIn && now.sharing && !now.audience && now.dayStart != null && lastPoint != null

    /** Where I am, for "How is it?". Null when the server wouldn't take it: not skiing now, or not sharing my place. */
    fun reportFrom(now: Now): TrackPoint? =
        lastPoint?.takeIf { now.signedIn && now.sharing && now.dayStart != null && now.time - it.time < REPORT_FIX_S }

    fun reported(status: Int) { if (status in 200..299) placed = true }

    /** Signed out: none of my positions waits to be sent. */
    fun clear() {
        lastPoint = null
        left = false
        hadAudience = false
        breakFrom = null
        channel.clear()
        day.clear()
    }

    // ---------------------------------------------------------------- friends'

    /** On each tick of the loop ([tickS] apart). */
    fun round(now: Now): Round {
        if (now.dayStart == null) breakFrom = null
        if (!now.signedIn || !now.online) return Round(poll = false, again = false, checkFriends = false)
        val first = now.audience && !hadAudience
        hadAudience = now.audience
        if (first) pollAt = 0.0
        val again = first && lastPoint?.let { now.time - it.time < 600 } == true
        // On screen, friends are looked for anyway (SocialPoll); not while recording in the pocket.
        val check = !now.audience && !now.foreground && now.recording && now.time - friendCheckAt >= LiveSharing.FRIEND_CHECK_S
        if (check) friendCheckAt = now.time
        val every = if (now.foreground) 15.0 else if (now.recording) 60.0 else 120.0
        return Round(now.time - pollAt >= every - 1 && mayPoll(now), again, check)
    }

    fun mayPoll(now: Now): Boolean = now.signedIn && now.online && backoff.ready(now.time)

    /** A poll starts. */
    fun polling(time: Double) { pollAt = time }

    /** The server answered the poll. */
    fun polled(): Log? = backoff.succeeded().takeIf { it > 0 }?.let { Log("locations_recovered", mapOf("failures" to it)) }

    /** The poll failed with [status]. True when it's worth logging: the first of a streak. */
    fun pollFailed(status: Int, time: Double): Boolean =
        // Signed out on the server: the session is gone, so polls stop by themselves.
        !Backoff.isSignedOut(status) && backoff.failed(time)

    /**
     * The poll for friends' positions is also my sign of life: friends read "last seen 1 min ago" while my phone lies
     * on a hut's table without a new fix. Only during a real day, shared, with my place on the server and still in
     * the ski area. No call, no fix and no wake-up of its own, and nothing is caught up on later: a phone that sleeps
     * or has no signal really wasn't seen.
     */
    fun checksIn(now: Now): Boolean =
        now.signedIn && now.sharing && now.audience && now.dayStart != null && placed && !left && lastPoint != null

    /** The server answered a poll that [checksIn]. After a break, once: how well the phone kept in touch. */
    fun checkedIn(time: Double): Log? {
        val fixAt = lastPoint?.time ?: return null
        val from = breakFrom
        if (time - fixAt > BREAK_S) {
            if (from == null) { breakFrom = fixAt; seenAt = fixAt; checkIns = 0; longestGap = 0.0 }
            checkIns++
            longestGap = maxOf(longestGap, time - seenAt)
            seenAt = time
            return null
        }
        if (from == null) return null
        breakFrom = null
        return Log("break_check_ins", mapOf("minutes" to ((fixAt - from) / 60).toInt(), "n" to checkIns,
            "longestGapS" to maxOf(longestGap, fixAt - seenAt).toInt()))
    }

    companion object {
        const val PAUSED_BODY = """{"paused":true}"""
        private const val AWAY_RETRY_S = 60.0
        private const val PAUSE_RETRY_S = 14.0
        private const val LATE_S = 120.0
        /** The server believes a place for half an hour (server/conditions.js, HERE_S). */
        private const val REPORT_FIX_S = 30 * 60.0
        /** No fix for this long: a break (friends see an old position then, see the apps' isStale). */
        private const val BREAK_S = 180.0

        /** Seconds between two [round]s. */
        fun tickS(foreground: Boolean): Double = if (foreground) 15.0 else 60.0

        private fun localDay(time: Double): String =
            Instant.fromEpochMilliseconds((time * 1000).toLong()).toLocalDateTime(TimeZone.currentSystemDefault()).date.toString()
    }
}
