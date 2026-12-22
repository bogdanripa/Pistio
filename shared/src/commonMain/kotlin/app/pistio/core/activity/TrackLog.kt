package app.pistio.core.activity

import app.pistio.core.PistioJson
import app.pistio.core.TrackPoint

/**
 * The day being recorded, on disk: every save adds only the fixes since the last one, so a whole day costs a few MB of
 * writing instead of rewriting the track each time. The app writes what [next] says and reports back with [written];
 * [PistioJson.decodePoints] reads the file, whatever a dead battery cut off at its end.
 *
 * A recording only ever grows; when its points are replaced or a new day begins, call [start]. Not thread-safe.
 */
class TrackLog {
    /** [text] to add at the end of the file, or, when [whole], to put in its place. */
    class Write internal constructor(val text: String, val whole: Boolean, internal val count: Int)

    private var saved = 0
    private var whole = true

    /** The next save writes the whole track over whatever is there. */
    fun start() { saved = 0; whole = true }

    /**
     * The file found at launch, and its [points]: the recording goes on in it. A file from an older version (one JSON
     * list) is replaced by the next save.
     */
    fun resume(text: String, points: List<TrackPoint>) {
        whole = text.trimStart().startsWith("[")
        saved = if (whole) 0 else points.size
    }

    /** What to write for [points], the recording so far; null when the file has it all. */
    fun next(points: List<TrackPoint>): Write? =
        if (points.size <= saved) null
        else Write(PistioJson.encodeLines(points.subList(saved, points.size)), whole, points.size)

    /** A failed write may have left half of it: the next one writes the whole track again. */
    fun written(w: Write, ok: Boolean) { if (ok) { saved = w.count; whole = false } else start() }
}
