package app.pistio.core.activity

import app.pistio.core.TrackPoint
import kotlinx.datetime.Instant
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.Serializable
import kotlin.math.roundToLong
import kotlin.uuid.Uuid

@Serializable
enum class TrackSource { RECORDED, GPX, SKIZ }

/** One day of skiing. Original points are kept verbatim; segments and stats can be recomputed. */
@Serializable
data class SkiDay(
    val id: String,
    val name: String?,
    val source: TrackSource,
    val originalFileName: String?,
    val points: List<TrackPoint>,
    val segments: List<ActivitySegment>,
    val stats: SkiDayStats,
    val resortId: String? = null,
    val importedAt: Double? = null,
) {
    val start: Double get() = points.firstOrNull()?.time ?: 0.0
    val end: Double get() = points.lastOrNull()?.time ?: 0.0
    val fingerprint: String get() = fingerprint(points)

    /** Re-derive segments and stats with the current algorithms; points are untouched. */
    fun recomputed(): SkiDay = create(name, source, originalFileName, points, resortId, importedAt, id)

    companion object {
        fun create(
            name: String?,
            source: TrackSource,
            originalFileName: String?,
            points: List<TrackPoint>,
            resortId: String? = null,
            importedAt: Double? = null,
            id: String = Uuid.random().toString(),
        ): SkiDay {
            val segmenter = ActivitySegmenter()
            val segments = segmenter.segment(points)
            return SkiDay(id, name, source, originalFileName, points, segments,
                StatsCalculator.compute(points, segments, segmenter), resortId, importedAt)
        }

        /** Content fingerprint for duplicate detection, independent of file name and format. */
        fun fingerprint(points: List<TrackPoint>): String {
            val f = points.firstOrNull() ?: return "empty"
            val l = points.last()
            fun r(x: Double) = (x * 10_000).roundToLong()
            return "${(f.time / 60).toLong()}-${(l.time / 60).toLong()}-${r(f.coordinate.latitude)},${r(f.coordinate.longitude)}"
        }
    }
}

/** Listing entry for the logbook; full points live in one file per day. */
@Serializable
data class DaySummary(
    val id: String,
    val name: String?,
    val start: Double,
    val end: Double,
    val source: TrackSource,
    val originalFileName: String?,
    val stats: SkiDayStats,
    val resortId: String?,
    val fingerprint: String,
) {
    /** Ski season label, e.g. "2024/25" (seasons start in July so northern winters stay together). */
    fun season(timeZone: TimeZone = TimeZone.currentSystemDefault()): String {
        val dt = Instant.fromEpochMilliseconds((start * 1000).toLong()).toLocalDateTime(timeZone)
        val y = if (dt.monthNumber >= 7) dt.year else dt.year - 1
        return "$y/${((y + 1) % 100).toString().padStart(2, '0')}"
    }

    companion object {
        fun of(day: SkiDay) = DaySummary(day.id, day.name, day.start, day.end, day.source,
            day.originalFileName, day.stats, day.resortId, day.fingerprint)
    }
}

/** Seasons and lifetime totals over the logbook — shared so both apps show identical numbers. */
object Logbook {
    data class Season(val label: String, val days: List<DaySummary>, val totals: SkiDayStats)

    fun lifetime(days: List<DaySummary>): SkiDayStats = SkiDayStats.combine(days.map { it.stats })

    fun seasons(days: List<DaySummary>, timeZone: TimeZone = TimeZone.currentSystemDefault()): List<Season> =
        days.groupBy { it.season(timeZone) }
            .map { (label, list) ->
                val sorted = list.sortedByDescending { it.start }
                Season(label, sorted, SkiDayStats.combine(sorted.map { it.stats }))
            }
            .sortedByDescending { it.label }

    /** GPX 1.1 export of a day (keeps the original points). */
    fun toGpx(day: SkiDay): String = buildString {
        append("""<?xml version="1.0" encoding="UTF-8"?>""").append('\n')
        append("""<gpx version="1.1" creator="Pistio" xmlns="http://www.topografix.com/GPX/1/1">""").append('\n')
        append("<trk><name>").append(escape(day.name ?: "Ski day")).append("</name><trkseg>\n")
        for (p in day.points) {
            append("<trkpt lat=\"${p.coordinate.latitude}\" lon=\"${p.coordinate.longitude}\">")
            p.altitude?.let { append("<ele>$it</ele>") }
            append("<time>").append(Instant.fromEpochMilliseconds((p.time * 1000).roundToLong())).append("</time></trkpt>\n")
        }
        append("</trkseg></trk></gpx>\n")
    }

    private fun escape(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
}
