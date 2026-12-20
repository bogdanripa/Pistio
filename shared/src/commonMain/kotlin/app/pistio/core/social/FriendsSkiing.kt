package app.pistio.core.social

import app.pistio.core.i18n.Lang
import app.pistio.core.i18n.Speech
import kotlinx.datetime.Instant
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime

/**
 * "Sergiu and Daniel are already skiing. Let's go!" on the Start card, before my own day has started.
 *
 * The friends come from the live-locations poll the app already runs (no extra calls, no location use of
 * its own): only friends the server already shows me, i.e. at the same ski area as me, and only those it
 * marks as recording a day right now. Pure logic; the apps draw the avatars and the line.
 */
object FriendsSkiing {
    /** One friend as the live-locations poll last saw them (times in epoch seconds). */
    data class Seen(
        val id: String,
        val name: String,
        /** The server says they're recording a day (null from an older server: judged by [updatedAt]). */
        val skiing: Boolean?,
        /** Sharing paused (or no position): never counted. */
        val paused: Boolean,
        val updatedAt: Double,
    )

    /** Older than this, what the phone last heard is not "now" any more (offline, or a friend who stopped). */
    const val MAX_AGE_S = 2 * 3600.0

    /** Without the server's flag: a position this fresh means they're recording (sent every 10 s to 1 min). */
    const val FRESH_S = 30 * 60.0

    /**
     * Who to show, most recently seen first. Nothing while I'm recording or for demo accounts, nothing when the
     * last answer from the server ([loadedAt]) is over [MAX_AGE_S] old, and only friends seen today (local) and
     * within [MAX_AGE_S].
     */
    fun who(friends: List<Seen>, loadedAt: Double?, now: Double, recording: Boolean, demo: Boolean, zone: TimeZone): List<Seen> {
        if (recording || demo || loadedAt == null || now - loadedAt > MAX_AGE_S) return emptyList()
        val today = day(now, zone)
        return friends
            .filter { f ->
                !f.paused && (f.skiing ?: (now - f.updatedAt <= FRESH_S)) &&
                    now - f.updatedAt <= MAX_AGE_S && day(f.updatedAt, zone) == today
            }
            .distinctBy { it.id }
            .sortedByDescending { it.updatedAt }
    }

    /**
     * Only while I'm at the same ski area: [myArea] is the box of the area I'm in now (null when I'm away from the
     * slopes or only exploring another area), and each friend counts only when their last position ([where]) is in
     * it, with [MARGIN_M] to spare. At home I never read "Sergiu is already skiing".
     */
    fun atMyArea(friends: List<Seen>, where: Map<String, app.pistio.core.Coordinate>, myArea: app.pistio.core.BoundingBox?): List<Seen> {
        val box = myArea?.expanded(MARGIN_M) ?: return emptyList()
        return friends.filter { f -> where[f.id]?.let { box.contains(it) } == true }
    }

    const val MARGIN_M = 2_000.0

    /** For Swift, which can't use default arguments: the phone's time zone. */
    fun who(friends: List<Seen>, loadedAt: Double?, now: Double, recording: Boolean, demo: Boolean): List<Seen> =
        who(friends, loadedAt, now, recording, demo, TimeZone.currentSystemDefault())

    /**
     * "Sergiu is already skiing. Let's go!", "Sergiu and Daniel are …", "Sergiu, Daniel and 3 others are …".
     * Empty for no names.
     */
    fun line(names: List<String>, sp: Speech): String {
        val n = names.map { firstName(it) }
        val ro = sp.lang == Lang.RO
        return when (n.size) {
            0 -> ""
            1 -> if (ro) "${n[0]} schiază deja. Hai!" else "${n[0]} is already skiing. Let's go!"
            2 -> if (ro) "${n[0]} și ${n[1]} schiază deja. Hai!" else "${n[0]} and ${n[1]} are already skiing. Let's go!"
            else -> {
                val more = n.size - 2
                if (ro) "${n[0]}, ${n[1]} și încă ${roMore(more)} schiază deja. Hai!"
                else "${n[0]}, ${n[1]} and $more ${if (more == 1) "other" else "others"} are already skiing. Let's go!"
            }
        }
    }

    /** "un prieten", "3 prieteni", "20 de prieteni". */
    private fun roMore(n: Int): String = if (n == 1) "un prieten" else Speech.roCount(n, "prieten", "prieteni")

    /** "Sergiu Popescu" -> "Sergiu" (the demo marker goes too); the whole name if that's all there is. */
    fun firstName(name: String): String {
        val clean = name.removeSuffix(" (demo)").trim()
        return clean.substringBefore(' ').ifEmpty { clean }
    }

    private fun day(t: Double, zone: TimeZone) = Instant.fromEpochMilliseconds((t * 1000).toLong()).toLocalDateTime(zone).date
}
