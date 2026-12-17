package app.pistio.core.importing

import app.pistio.core.TrackPoint
import app.pistio.core.activity.SkiDay
import app.pistio.core.activity.TrackSource

class ImportFile(val name: String, val data: ByteArray)

enum class ImportStatus { IMPORTED, DUPLICATE, FAILED }

/** Outcome for one file of a bulk import. */
data class ImportItemResult(
    val fileName: String,
    val status: ImportStatus,
    /** Days created (IMPORTED). */
    val days: List<SkiDay> = emptyList(),
    /** Human-readable reason (FAILED). */
    val message: String? = null,
) {
    val dayCount: Int get() = days.size
    fun withoutPoints() = copy(days = emptyList())
}

/** Turns GPX / SKIZ files into ski days, splitting multi-day files and skipping duplicates. */
class TrackImporter(
    /** A gap this long (seconds) starts a new day. */
    val dayGap: Double = 6 * 3600.0,
    /** Days with fewer points are discarded as noise. */
    val minimumDayPoints: Int = 20,
) {
    data class Parsed(val name: String?, val points: List<TrackPoint>, val source: TrackSource)

    fun parse(fileName: String, data: ByteArray): Parsed {
        val ext = fileName.substringAfterLast('.', "").lowercase()
        return when {
            ext == "gpx" -> GpxParser.parse(data).let { Parsed(it.name, it.points, TrackSource.GPX) }
            ext == "skiz" -> SkizParser.parse(data).let { Parsed(it.name, it.points, TrackSource.SKIZ) }
            ZipArchive.isZip(data) -> SkizParser.parse(data).let { Parsed(it.name, it.points, TrackSource.SKIZ) }
            data.copyOf(minOf(512, data.size)).decodeToString().contains("<gpx") ->
                GpxParser.parse(data).let { Parsed(it.name, it.points, TrackSource.GPX) }
            else -> throw ImportException("Unsupported file type: ${ext.ifEmpty { fileName }}")
        }
    }

    fun splitDays(points: List<TrackPoint>): List<List<TrackPoint>> {
        val days = mutableListOf<List<TrackPoint>>()
        var current = mutableListOf<TrackPoint>()
        for (p in points) {
            val last = current.lastOrNull()
            if (last != null && p.time - last.time > dayGap) {
                days += current
                current = mutableListOf()
            }
            current += p
        }
        if (current.isNotEmpty()) days += current
        return days.filter { it.size >= minimumDayPoints }
    }

    /**
     * Imports a batch. [existingFingerprints] are days already in the logbook; duplicates within
     * the batch are caught too, so re-running an import is always safe.
     */
    fun importFiles(files: List<ImportFile>, existingFingerprints: Set<String>, now: Double): List<ImportItemResult> {
        val seen = existingFingerprints.toMutableSet()
        return files.map { file ->
            try {
                val parsed = parse(file.name, file.data)
                var dupes = 0
                val days = splitDays(parsed.points).mapNotNull { chunk ->
                    val day = SkiDay.create(parsed.name, parsed.source, file.name, chunk, importedAt = now)
                    if (!seen.add(day.fingerprint)) { dupes++; null } else day
                }
                when {
                    days.isNotEmpty() -> ImportItemResult(file.name, ImportStatus.IMPORTED, days)
                    dupes > 0 -> ImportItemResult(file.name, ImportStatus.DUPLICATE)
                    else -> ImportItemResult(file.name, ImportStatus.FAILED, message = "No ski day long enough to import")
                }
            } catch (e: Exception) {
                ImportItemResult(file.name, ImportStatus.FAILED, message = e.message ?: "Could not read file")
            }
        }
    }
}
