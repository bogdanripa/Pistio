package app.pistio.android.data

import app.pistio.android.Diag
import app.pistio.core.PistioJson
import app.pistio.core.TrackPoint
import app.pistio.core.activity.TrackLog
import java.io.File
import java.io.FileOutputStream

/** The day being recorded, on disk (Shared [TrackLog]): each save adds the fixes since the last one. */
class RecordingFile(private val file: File) {
    private val log = TrackLog()

    /** Which recording the file belongs to: a save that comes late, after its day ended, is dropped. */
    @Volatile var recording = 0
        private set

    /** The recording an ended process left behind; empty when there's none. */
    @Synchronized fun resume(): List<TrackPoint> {
        if (!file.exists()) return emptyList()
        val text = runCatching { file.readText() }.getOrNull() ?: return emptyList()
        val points = runCatching { PistioJson.decodePoints(text) }.getOrNull() ?: return emptyList()
        log.resume(text, points)
        return points
    }

    /** Says that a day was started, until it has fixes to save. Not for a demo morning or a day that's over ([start]). */
    private val begun = File(file.parentFile, "begun")

    /** A new day, at [now] (ms). */
    @Synchronized fun begin(now: Long) { start(); file.delete(); begun.writeWhole("$now") }

    /** When the day began that an ended process left without a single fix; null when there's none, or it was over an hour ago. */
    @Synchronized fun begunLately(now: Long): Long? =
        runCatching { begun.readText().trim().toLong() }.getOrNull()?.takeIf { now - it in 0..3_600_000L }

    /** The recording's points were replaced, or it's over: the next save writes all of them. */
    @Synchronized fun start() { recording++; log.start(); begun.delete() }

    @Synchronized fun save(points: List<TrackPoint>, of: Int) {
        if (of != recording) return
        val w = log.next(points) ?: return
        log.written(w, if (w.whole) file.writeWhole(w.text) else append(w.text))
    }

    private fun append(text: String): Boolean = runCatching {
        FileOutputStream(file, true).use { it.write(text.toByteArray()); it.fd.sync() }
    }.onFailure { Diag.log("storage", "append_failed", mapOf("folder" to file.parentFile?.name, "error" to it.javaClass.simpleName), "error") }.isSuccess

    /** The day is over: its track goes on under [to]. */
    @Synchronized fun moveTo(to: File) { start(); file.renameTo(to) }

    @Synchronized fun delete() { start(); file.delete() }
}
