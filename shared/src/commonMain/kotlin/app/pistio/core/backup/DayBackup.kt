package app.pistio.core.backup

import app.pistio.core.activity.DaySummary
import kotlinx.datetime.Instant
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** A backed-up day: its id and which version of its track ([DayBackup.rev]). */
@Serializable
data class BackupDay(val id: String, val rev: String)

/** GET /api/backup: what the server holds for this account, and the days deleted from it. */
@Serializable
data class BackupListing(val days: List<BackupDay> = emptyList(), val deleted: List<BackupDay> = emptyList())

/** Whose day it is on this phone, and the version last known to be in their backup (null: not there yet). */
@Serializable
data class DayMark(val owner: String, val rev: String? = null)

/** A day deleted on this phone that its owner's backup hasn't heard about yet. */
@Serializable
data class DayDelete(val owner: String, val id: String, val rev: String)

@Serializable
data class LastSync(val at: Double, /** Some days are still waiting for Wi-Fi. */ val partial: Boolean = false)

/**
 * What the phone remembers about the backup, saved after every change. Per account, because the Logbook stays on the
 * phone after a sign-out: one person's days never go to the account of whoever signs in next.
 */
@Serializable
data class BackupMemory(
    val days: Map<String, DayMark> = emptyMap(),
    val deletes: List<DayDelete> = emptyList(),
    val last: Map<String, LastSync> = emptyMap(),
) {
    /** These days are [user]'s, unless they already belong to someone. */
    fun claim(ids: List<String>, user: String): BackupMemory {
        val fresh = ids.filter { it !in days }
        return if (fresh.isEmpty()) this else copy(days = days + fresh.associateWith { DayMark(user) })
    }

    /** [rev] of this day is in [user]'s backup. */
    fun synced(id: String, rev: String, user: String): BackupMemory = copy(days = days + (id to DayMark(user, rev)))

    /** The skier deleted [day] here: its owner's backup is told at the next sync. */
    fun deleted(day: DaySummary, user: String?): BackupMemory {
        val owner = days[day.id]?.owner ?: user ?: return this
        return copy(days = days - day.id, deletes = deletes + DayDelete(owner, day.id, DayBackup.rev(day)))
    }

    /** Gone from this phone because it was deleted on another one: nothing to tell the server. */
    fun forgotten(id: String): BackupMemory = copy(days = days - id)

    fun deleteSent(d: DayDelete): BackupMemory = copy(deletes = deletes - d)

    fun finished(user: String, now: Double, partial: Boolean): BackupMemory = copy(last = last + (user to LastSync(now, partial)))

    fun encode(): String = json.encodeToString(serializer(), this)

    companion object {
        private val json = Json { ignoreUnknownKeys = true }

        fun decode(s: String?): BackupMemory =
            s?.let { runCatching { json.decodeFromString(serializer(), it) }.getOrNull() } ?: BackupMemory()

        fun decodeListing(s: String): BackupListing? = runCatching { json.decodeFromString(BackupListing.serializer(), s) }.getOrNull()
    }
}

/** One sync, in the order the app does it: [deletes], [removals], [uploads], [downloads] (newest days first). */
data class BackupPlan(
    /** Deleted here: tell the server. */
    val deletes: List<DayDelete>,
    /** Deleted on another phone: remove them here. */
    val removals: List<String>,
    val uploads: List<BackupDay>,
    val downloads: List<BackupDay>,
    /** Already the same on both sides. */
    val matched: List<BackupDay>,
) {
    /** On a mobile connection only the newest few go now; the rest wait for Wi-Fi. */
    fun limited(maxTransfers: Int): BackupPlan {
        val up = uploads.take(maxTransfers)
        return copy(uploads = up, downloads = downloads.take(maxTransfers - up.size))
    }

    val transfers: Int get() = uploads.size + downloads.size
}

/**
 * The Logbook's backup and sync, once a day and right after sign-in. Days live on the phone; the server keeps a copy of
 * each (server/backup.js). Both ways in one go: days the server lacks go up, days this phone lacks come down, so a new
 * phone gets everything back and two phones end up with the same Logbook.
 *
 * When in doubt a day is kept: it is only removed here when this phone knows that exact version was backed up and it
 * was deleted since.
 */
object DayBackup {
    /** How many days a sync moves on a mobile connection (about 0.3 MB each). */
    const val MOBILE_MAX = 15

    /** From this local hour the day's skiing is normally over, so one daily sync includes today. */
    private const val EVENING_HOUR = 17

    /**
     * The version of a day's track, equal on every phone for the same track: "<start minute>-<end minute>-<hash>".
     * Safe in a URL and without the position that [DaySummary.fingerprint] holds.
     */
    fun rev(day: DaySummary): String {
        var h = 0x811c9dc5u
        for (c in day.fingerprint) h = (h xor c.code.toUInt()) * 16777619u
        fun minute(t: Double) = (t / 60).toLong().coerceAtLeast(0)
        return "${minute(day.start)}-${minute(day.end)}-${h.toString(16).padStart(8, '0')}"
    }

    /**
     * Should the daily sync run now? Once per calendar day: from 17:00, or earlier when a whole day has passed (someone
     * who only opens the app in the morning). Never during a recording. [metered]: a mobile connection.
     */
    fun due(memory: BackupMemory, user: String, now: Double, recording: Boolean, metered: Boolean,
            timeZone: TimeZone = TimeZone.currentSystemDefault()): Boolean {
        if (recording) return false
        val last = memory.last[user] ?: return true
        // The clock was moved back.
        if (last.at > now + 3600) return true
        if (last.partial && !metered) return true
        fun local(t: Double) = Instant.fromEpochMilliseconds((t * 1000).toLong()).toLocalDateTime(timeZone)
        val t = local(now)
        return t.date != local(last.at).date && (t.hour >= EVENING_HOUR || now - last.at >= 24 * 3600)
    }

    /** Swift has no default arguments. */
    fun isDue(memory: BackupMemory, user: String, now: Double, recording: Boolean, metered: Boolean): Boolean =
        due(memory, user, now, recording, metered)

    /** [local]: the Logbook's days whose track is really on the phone. */
    fun plan(memory: BackupMemory, user: String, local: List<DaySummary>, remote: BackupListing): BackupPlan {
        val deletes = memory.deletes.filter { it.owner == user }
        val there = remote.days
            .filterNot { r -> deletes.any { it.id == r.id || it.rev == r.rev } }
            .groupBy { it.id }.values.map { versions -> versions.reduce { a, b -> if (longer(b.rev, a.rev)) b else a } }
        val thereById = there.associateBy { it.id }
        val thereRevs = there.map { it.rev }.toSet()

        val mine = local.filter { memory.days[it.id]?.owner.let { o -> o == null || o == user } }
            .sortedByDescending { it.start }.map { BackupDay(it.id, rev(it)) }
        val removals = mine.filter { d ->
            memory.days[d.id]?.rev == d.rev && d.id !in thereById && d.rev !in thereRevs &&
                remote.deleted.any { it.id == d.id || it.rev == d.rev }
        }.map { it.id }.toSet()
        val kept = mine.filter { it.id !in removals }

        val matched = kept.filter { it.rev in thereRevs }
        val uploads = kept.filter { d -> d.rev !in thereRevs && thereById[d.id].let { it == null || longer(d.rev, it.rev) } }

        val localRevs = local.filter { it.id !in removals }.associate { it.id to rev(it) }
        val mineIds = kept.map { it.id }.toSet()
        val downloads = there.filter { r ->
            r.rev !in localRevs.values && localRevs[r.id].let { it == null || (r.id in mineIds && longer(r.rev, it)) }
        }.distinctBy { it.rev }.sortedByDescending { startMinute(it.rev) }
        return BackupPlan(deletes, removals.toList(), uploads, downloads, matched)
    }

    private fun startMinute(rev: String): Long = rev.substringBefore('-').toLongOrNull() ?: 0
    private fun minutes(rev: String): Long = rev.split('-').let { (it.getOrNull(1)?.toLongOrNull() ?: 0) - (it[0].toLongOrNull() ?: 0) }

    /** Is [a] the more complete version of a day than [b]? (A day grows when a recording goes on after a restart.) */
    private fun longer(a: String, b: String): Boolean = compareValuesBy(a, b, { minutes(it) }, { it }) > 0
}
