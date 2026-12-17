package app.pistio.core.importing

import app.pistio.core.Coordinate
import app.pistio.core.TrackPoint
import kotlinx.datetime.Instant
import kotlin.math.abs

class ImportException(message: String) : Exception(message)

data class ParsedTrack(val name: String?, val points: List<TrackPoint>)

/**
 * GPX 1.0/1.1 reader for `trkpt` (and `rtept`) elements. A small purpose-built scanner rather than
 * a full XML parser, so it runs unchanged on Android, iOS and the JVM. Points without a timestamp
 * are dropped: time is needed to rebuild days and speeds.
 */
object GpxParser {
    private val pointRegex = Regex("""<(?:\w+:)?(?:trkpt|rtept)\b([^>]*?)(?:/>|>([\s\S]*?)</(?:\w+:)?(?:trkpt|rtept)>)""")
    private val latRegex = Regex("""\blat\s*=\s*["']([^"']+)["']""")
    private val lonRegex = Regex("""\blon\s*=\s*["']([^"']+)["']""")
    private val eleRegex = Regex("""<(?:\w+:)?ele>\s*([^<]+?)\s*</""")
    private val timeRegex = Regex("""<(?:\w+:)?time>\s*([^<]+?)\s*</""")
    private val trkNameRegex = Regex("""<(?:\w+:)?trk\b[^>]*>\s*<(?:\w+:)?name>\s*(?:<!\[CDATA\[)?([^<\]]*)""")

    fun parse(data: ByteArray): ParsedTrack {
        val text = data.decodeToString()
        if (!text.contains("<gpx", ignoreCase = true)) throw ImportException("Not a GPX file")
        val points = pointRegex.findAll(text).mapNotNull { m ->
            val attrs = m.groupValues[1]
            val body = m.groupValues[2]
            val lat = latRegex.find(attrs)?.groupValues?.get(1)?.toDoubleOrNull() ?: return@mapNotNull null
            val lon = lonRegex.find(attrs)?.groupValues?.get(1)?.toDoubleOrNull() ?: return@mapNotNull null
            val time = timeRegex.find(body)?.groupValues?.get(1)?.let(::parseIsoTime) ?: return@mapNotNull null
            val c = Coordinate(lat, lon)
            if (!c.isValid) return@mapNotNull null
            TrackPoint(time, c, altitude = eleRegex.find(body)?.groupValues?.get(1)?.toDoubleOrNull())
        }.sortedBy { it.time }.toList()
        if (points.isEmpty()) throw ImportException("File contains no timestamped GPS points")
        val name = trkNameRegex.find(text)?.groupValues?.get(1)?.trim()?.takeIf { it.isNotEmpty() }
        return ParsedTrack(name, points)
    }

    /** ISO-8601 to epoch seconds. GPX mandates UTC; a missing zone designator is read as UTC. */
    fun parseIsoTime(s: String): Double? {
        val v = s.trim()
        val withZone = if (v.endsWith("Z") || Regex("""[+-]\d\d:?\d\d$""").containsMatchIn(v)) v else v + "Z"
        return try {
            Instant.parse(withZone).toEpochMilliseconds() / 1000.0
        } catch (e: IllegalArgumentException) {
            null
        }
    }
}

/**
 * Reads Ski Tracks `.skiz` files: a ZIP whose `Nodes.csv` holds one fix per line.
 * There is no published spec. The layout below is what Ski Tracks 3 writes (checked against real
 * exports from 2024 and 2026, which have no header row):
 *
 *     timestamp, latitude, longitude, altitude, course, speed, hAccuracy, vAccuracy
 *
 * with Unix-second timestamps. The reader is defensive (header rows, millisecond timestamps,
 * swapped coordinates, embedded GPX). Validate it against real backups.
 */
object SkizParser {
    fun parse(data: ByteArray): ParsedTrack {
        val zip = try { ZipArchive(data) } catch (e: Exception) { throw ImportException("Not a valid .skiz archive") }
        val name = zip.entry("Track.xml")?.let { runCatching { trackName(zip.extract(it).decodeToString()) }.getOrNull() }
        zip.entry("Nodes.csv")?.let { entry ->
            val pts = parseNodesCsv(zip.extract(entry).decodeToString())
            if (pts.isNotEmpty()) return ParsedTrack(name, pts)
        }
        zip.entries.firstOrNull { it.path.endsWith(".gpx", ignoreCase = true) }?.let {
            val gpx = GpxParser.parse(zip.extract(it))
            return ParsedTrack(name ?: gpx.name, gpx.points)
        }
        throw ImportException("File contains no timestamped GPS points")
    }

    private data class Layout(val time: Int = 0, val lat: Int = 1, val lon: Int = 2, val alt: Int = 3,
                              val speed: Int = 5, val hAcc: Int = 6)

    private fun layoutFor(header: List<String>): Layout? {
        val h = header.map { it.trim().lowercase() }
        fun idx(vararg names: String) = h.indexOfFirst { it in names }.takeIf { it >= 0 }
        val t = idx("time", "timestamp", "date") ?: return null
        val lat = idx("lat", "latitude") ?: return null
        val lon = idx("lon", "lng", "longitude") ?: return null
        return Layout(time = t, lat = lat, lon = lon, alt = idx("alt", "altitude", "elevation") ?: -1, speed = idx("speed") ?: -1,
            hAcc = idx("hacc", "horizontalaccuracy", "haccuracy") ?: -1)
    }

    fun parseNodesCsv(text: String): List<TrackPoint> {
        val lines = text.lineSequence().filter { it.isNotBlank() }.toMutableList()
        if (lines.isEmpty()) return emptyList()
        var layout = Layout()
        val first = lines[0].split(',')
        if (first.firstOrNull()?.trim()?.toDoubleOrNull() == null) {
            layoutFor(first)?.let { layout = it }
            lines.removeAt(0)
        }
        return lines.mapNotNull { line ->
            val f = line.split(',').map { it.trim().toDoubleOrNull() }
            fun v(i: Int) = if (i in f.indices) f[i] else null
            var t = v(layout.time) ?: return@mapNotNull null
            var lat = v(layout.lat) ?: return@mapNotNull null
            var lon = v(layout.lon) ?: return@mapNotNull null
            if (t > 100_000_000_000) t /= 1000 // milliseconds
            if (abs(lat) > 90 && abs(lon) <= 90) { val tmp = lat; lat = lon; lon = tmp }
            val c = Coordinate(lat, lon)
            if (!c.isValid) return@mapNotNull null
            TrackPoint(t, c, altitude = v(layout.alt), horizontalAccuracy = v(layout.hAcc)?.takeIf { it >= 0 },
                speed = v(layout.speed)?.takeIf { it >= 0 })
        }.sortedBy { it.time }
    }

    fun trackName(xml: String): String? =
        Regex("""name\s*=\s*"([^"]*)"""").find(xml)?.groupValues?.get(1)?.takeIf { it.isNotEmpty() }
}
