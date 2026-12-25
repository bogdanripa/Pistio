package app.pistio.android.data

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import app.pistio.android.Diag
import app.pistio.android.PistioApplication
import app.pistio.core.PistioJson
import app.pistio.core.Time
import app.pistio.core.activity.DaySummary
import app.pistio.core.activity.SkiDay
import app.pistio.core.backup.BackupMemory
import app.pistio.core.backup.DayBackup
import app.pistio.core.net.Backoff
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.LocalDateTime
import java.time.temporal.ChronoUnit
import java.util.concurrent.TimeUnit
import java.util.zip.Deflater
import java.util.zip.DeflaterOutputStream
import java.util.zip.Inflater
import java.util.zip.InflaterOutputStream

/**
 * The Logbook's backup (server/backup.js, Cloudflare R2): once a day, and right after sign-in, days the server lacks go
 * up and days this phone lacks come down. What to do is decided by Shared [DayBackup]; this does it. Days stay on the
 * phone either way, so nothing here ever blocks or fails in front of the skier. [user]: the signed-in account, null for
 * guests, developers and the store reviewer (they share one account).
 */
class DayBackupStore(
    context: Context, private val server: PistioServer, private val logbook: LogbookRepository, private val scope: CoroutineScope,
    private val user: () -> String?, private val recording: () -> Boolean,
) {
    private val file = File(context.filesDir, "sync/backup.json")
    /** Main thread only, like everything here except the marked IO. */
    private var memory = BackupMemory.decode(runCatching { file.readText() }.getOrNull())
        set(v) { if (v != field) { field = v; file.writeWhole(v.encode()) } }
    private val backoff = Backoff(baseS = 300.0, maxS = 6 * 3600.0)
    private val lock = Mutex()

    init {
        logbook.onAdded = { days -> user()?.let { me -> memory = memory.claim(days.map { it.id }, me) } }
        logbook.onDeleted = { day -> memory = memory.deleted(day, user()) }
        Connectivity.onBackOnline { scope.launch { syncIfDue("online") } }
        // In the evening, app closed: Android picks the moment, with a connection and enough battery.
        val now = LocalDateTime.now()
        val evening = now.toLocalDate().atTime(18, 30).let { if (it.isAfter(now)) it else it.plusDays(1) }
        runCatching { WorkManager.getInstance(context).enqueueUniquePeriodicWork("day-backup", ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<DayBackupWorker>(24, TimeUnit.HOURS)
                .setInitialDelay(ChronoUnit.MINUTES.between(now, evening), TimeUnit.MINUTES)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).setRequiresBatteryNotLow(true).build())
                .build()) }.onFailure { Diag.error("backup", "schedule_failed", it) }
    }

    /** The daily sync, if today's hasn't happened yet. */
    suspend fun syncIfDue(trigger: String) = withContext(Dispatchers.Main.immediate) {
        val me = user() ?: return@withContext
        if (backoff.ready(Time.now()) && DayBackup.due(memory, me, Time.now(), recording(), !Connectivity.unmetered)) sync(trigger)
    }

    /** Now, whatever the time (right after sign-in). */
    suspend fun sync(trigger: String): Unit = withContext(Dispatchers.Main.immediate) {
        val me = user() ?: return@withContext
        if (!server.hasSession || !Connectivity.isOnline || recording() || !lock.tryLock()) return@withContext
        try { run(trigger, me) } finally { lock.unlock() }
    }

    private suspend fun run(trigger: String, me: String) {
        val started = Time.now()
        logbook.ready()
        val (status, body) = server.backupListing()
        val listing = body?.let { BackupMemory.decodeListing(it) } ?: return failed("list", status, trigger)
        // A day listed without its file (lost once) counts as missing: the backup brings it back.
        val onDisk = withContext(Dispatchers.IO) { logbook.days.value.filter { logbook.file(it.id).exists() } }
        memory = memory.claim(logbook.days.value.map { it.id }, me)
        val full = DayBackup.plan(memory, me, onDisk, listing)
        val metered = !Connectivity.unmetered
        val plan = if (metered) full.limited(DayBackup.MOBILE_MAX) else full
        memory = plan.matched.fold(memory) { m, d -> m.synced(d.id, d.rev, me) }

        for (d in plan.deletes) {
            val s = server.backupDelete(d.id, d.rev)
            if (s !in 200..299) return failed("delete", s, trigger)
            memory = memory.deleteSent(d)
        }
        for (id in plan.removals) {
            logbook.remove(id)
            memory = memory.forgotten(id)
        }

        var up = 0; var down = 0; var skipped = 0; var bytes = 0L
        for (d in plan.uploads) {
            if (stopped(me)) return interrupted(trigger, up, down)
            val data = withContext(Dispatchers.IO) { runCatching { deflate(logbook.file(d.id).readBytes()) }.getOrNull() }
            if (data == null) { skipped++; continue }
            val s = server.backupPut(d.id, d.rev, data)
            when {
                s in 200..299 -> {
                    up++; bytes += data.size
                    // Deleted while it was going up: the pending deletion takes it off the server at the next sync.
                    if (logbook.days.value.any { it.id == d.id }) memory = memory.synced(d.id, d.rev, me)
                }
                wait(s) -> return failed("put", s, trigger)
                else -> skipped++
            }
        }
        for (d in plan.downloads) {
            if (stopped(me)) return interrupted(trigger, up, down)
            val (s, data) = server.backupGet(d.id, d.rev)
            if (data == null) { if (wait(s)) return failed("get", s, trigger); skipped++; continue }
            bytes += data.size
            // Only the very day that was asked for.
            val day: SkiDay? = withContext(Dispatchers.Default) {
                runCatching { PistioJson.decodeDay(inflate(data).decodeToString()) }.getOrNull()
                    ?.takeIf { it.id == d.id && DayBackup.rev(DaySummary.of(it)) == d.rev }
            }
            if (day == null) { skipped++; continue }
            if (!logbook.restore(day)) return failed("save", -1, trigger)
            memory = memory.synced(d.id, d.rev, me)
            down++
        }
        backoff.succeeded()
        val left = full.transfers - plan.transfers
        memory = memory.finished(me, Time.now(), partial = left > 0)
        Diag.log("backup", "synced", mapOf("trigger" to trigger, "days" to logbook.days.value.size, "up" to up, "down" to down,
            "removed" to plan.removals.size, "deletes" to plan.deletes.size, "skipped" to skipped, "waitingForWifi" to left,
            "bytes" to bytes, "metered" to metered, "ms" to ((Time.now() - started) * 1000).toInt()), if (skipped > 0) "warn" else "info")
    }

    /** A recording started, or someone else signed in: the rest goes next time. */
    private fun stopped(me: String) = recording() || user() != me

    private fun interrupted(trigger: String, up: Int, down: Int) {
        Diag.log("backup", "interrupted", mapOf("trigger" to trigger, "up" to up, "down" to down, "recording" to recording()))
    }

    private fun failed(step: String, status: Int, trigger: String) {
        // 503 backup_off (no bucket yet) lands here too: quiet, and tried again later.
        if (backoff.failed(Time.now())) Diag.log("backup", "failed", mapOf("step" to step, "status" to status, "trigger" to trigger,
            "retryInS" to backoff.waitS(Time.now()).toInt()), if (Backoff.isTransient(status)) "debug" else "warn")
    }

    /** No answer, a busy server or a lost session: stop here. Anything else is about this one day only. */
    private fun wait(status: Int) = Backoff.isTransient(status) || Backoff.isSignedOut(status) || status == 403

    companion object {
        /** Raw deflate, which both phones and the server speak. */
        fun deflate(data: ByteArray): ByteArray {
            val d = Deflater(Deflater.DEFAULT_COMPRESSION, true)
            return try { ByteArrayOutputStream().also { o -> DeflaterOutputStream(o, d).use { it.write(data) } }.toByteArray() } finally { d.end() }
        }

        fun inflate(data: ByteArray): ByteArray {
            val i = Inflater(true)
            return try { ByteArrayOutputStream().also { o -> InflaterOutputStream(o, i).use { it.write(data) } }.toByteArray() } finally { i.end() }
        }
    }
}

class DayBackupWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        runCatching { (applicationContext as PistioApplication).container.backup.syncIfDue("background") }
            .onFailure { Diag.error("backup", "worker_failed", it) }
        Diag.flush()
        return Result.success()
    }
}

/**
 * Whole or not at all: written next to the file, flushed to disk, then swapped in. A phone that dies halfway keeps the
 * old version. False when it couldn't be written.
 */
fun File.writeWhole(text: String): Boolean = runCatching {
    parentFile?.mkdirs()
    val tmp = File.createTempFile(name, ".tmp", parentFile)
    try {
        java.io.FileOutputStream(tmp).use { it.write(text.toByteArray()); it.fd.sync() }
        check(tmp.renameTo(this)) { "rename" }
    } finally { tmp.delete() }
}.onFailure { Diag.log("storage", "write_failed", mapOf("folder" to parentFile?.name, "error" to it.javaClass.simpleName), "error") }.isSuccess
