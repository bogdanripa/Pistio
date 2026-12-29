package app.pistio.core.activity

import app.pistio.core.BoundingBox
import app.pistio.core.i18n.Speech
import app.pistio.core.social.ArtShape
import app.pistio.core.social.ArtStep
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** The app's fonts, by what the phones call them: Anton, Manrope Bold, Manrope SemiBold. */
enum class PictureFont { DISPLAY, BOLD, SEMIBOLD }

/** One line of words: [x] is its left end and [y] the line it stands on; [spacing] is the extra room after each letter. */
class PictureText(val text: String, val font: PictureFont, val size: Double, val x: Double, val y: Double, val color: Long, val spacing: Double = 0.0)

/** The whole picture, back to front: [shapes], then [texts], then the white Pistio logo in its box. */
class DayPictureArt(
    val shapes: List<ArtShape>, val texts: List<PictureText>,
    val logoX: Double, val logoY: Double, val logoWidth: Double, val logoHeight: Double,
)

/**
 * The picture of a ski day that people share: where and when, the runs and lifts standing up like the mountain they were on,
 * in their speed colours, how far, how much down, how many runs, a line to smile about, and the Pistio logo. Laid out here once; the phones only draw it.
 *
 * What stays out of it: the time of day, the skier's name and anything recorded away from the runs and lifts (the way
 * from the hotel), because whoever gets the picture can pass it on. Top speed too: nobody should ski faster for a post.
 */
object DayPicture {
    /** 4:5: whole in an Instagram post and in a chat, and it fits a story. */
    const val WIDTH = 1080
    const val HEIGHT = 1350

    private const val SIDE = 72.0
    private const val WHITE = 0xFFFFFFFFL
    private const val TEAL = 0xFF00D8CCL
    private const val QUIET = 0xFFB4C0D8L
    private const val NIGHT = 0xFF020B22L
    /** The logo file's own shape. */
    private const val LOGO_SHAPE = 876.0 / 261.0

    /** A day without a run has nothing to show off. */
    fun has(day: DayInsights): Boolean = day.stats.runs > 0 && day.pieces.any { it.entry >= 0 && !it.lift }

    /** "Pistio Madonna di Campiglio.png": what the file is called where someone saves it. */
    fun fileName(place: String?): String {
        val clean = place.orEmpty().map { if (it.isLetterOrDigit() || it == '-') it else ' ' }.joinToString("").split(' ').filter { it.isNotEmpty() }
        return (listOf("Pistio") + clean).joinToString(" ").take(60).trim() + ".png"
    }

    /** [date] as the phone writes it; [measure] is how wide the phone draws a text at a size, without extra spacing. */
    fun art(day: DayInsights, place: String?, date: String, sp: Speech, measure: (String, PictureFont, Double) -> Double): DayPictureArt {
        val shapes = mutableListOf<ArtShape>()
        val texts = mutableListOf<PictureText>()
        val wide = WIDTH - 2 * SIDE
        fun width(s: String, font: PictureFont, size: Double, spacing: Double = 0.0) = measure(s, font, size) + spacing * s.length

        // A night sky with snow in it.
        shapes += ArtShape(rect(0.0, 0.0, WIDTH.toDouble(), HEIGHT.toDouble()), fill = NIGHT, fillEnd = 0xFF0A2F9EL, top = 0.0, bottom = HEIGHT.toDouble())
        for (i in 0 until 32) shapes += flake((i * 733 + 90) % WIDTH + 0.0, (i * i * 97 + i * 31) % 580 + 290.0, 2.5 + (i * 7) % 4)

        // Where, when.
        var y = 112.0
        if (place != null) texts += PictureText(date.uppercase(), PictureFont.BOLD, 32.0, SIDE, y, TEAL, 2.5)
        val (lines, size) = title((place ?: date).uppercase(), wide) { s, z -> measure(s, PictureFont.DISPLAY, z) }
        y += if (place != null) 24.0 else -40.0
        for (l in lines) {
            y += size * 1.12
            texts += PictureText(l, PictureFont.DISPLAY, size, SIDE, y, WHITE)
        }

        // How far, as large as it goes; how much down and how many runs beside it.
        val far = DayInsights.distance(day.stats.downhillDistance, sp)
        val huge = fit(far, 230.0, 110.0, wide * .62) { s, z -> measure(s, PictureFont.DISPLAY, z) }
        texts += PictureText(far, PictureFont.DISPLAY, huge, SIDE - 4, NUMBERS, WHITE)
        val beside = SIDE + max(wide * .66, measure(far, PictureFont.DISPLAY, huge) + 40)
        val room = WIDTH - SIDE - beside
        val rest = listOf(DayInsights.distance(day.stats.verticalDescent, sp) to DayStat.VERTICAL, "${day.stats.runs}" to DayStat.RUNS)
            .map { (number, what) -> number to LogbookWords.stat(what, sp).uppercase() }
        val big = rest.minOf { (number, _) -> fit(number, 80.0, 40.0, room) { s, z -> measure(s, PictureFont.DISPLAY, z) } }
        val small = rest.minOf { (_, label) -> fit(label, 25.0, 15.0, room) { s, z -> width(s, PictureFont.BOLD, z, 1.5) } }
        rest.forEachIndexed { i, (number, label) ->
            val line = NUMBERS - 130 + i * 130
            texts += PictureText(number, PictureFont.DISPLAY, big, beside, line - 40, TEAL)
            texts += PictureText(label, PictureFont.BOLD, small, beside, line, WHITE, 1.5)
        }
        // Something to smile about.
        val brag = brag(day, sp)
        val z = fit(brag, 36.0, 20.0, wide) { s, z -> measure(s, PictureFont.BOLD, z) }
        texts += PictureText(brag, PictureFont.BOLD, z, SIDE, NUMBERS + 76, WHITE)

        // Who made it.
        val logo = 84.0
        val site = "pistioapp.com"
        texts += PictureText(site, PictureFont.BOLD, 32.0, WIDTH - SIDE - measure(site, PictureFont.BOLD, 32.0), 1291.0, WHITE)

        shapes += mountain(day, SIDE + 10, y + 60, WIDTH - SIDE - 10, NUMBERS - 300)
        return DayPictureArt(shapes, texts, SIDE, 1238.0, logo * LOGO_SHAPE, logo)
    }

    private const val NUMBERS = 1112.0

    /** What the day's descent compares to; a short day has its longest run instead. */
    private fun brag(day: DayInsights, sp: Speech): String {
        val down = day.stats.verticalDescent
        val towers = (down / EIFFEL_TOWER).toInt()
        return when {
            down >= EVEREST -> sp.texts.moreThanAnEverest
            towers >= 2 -> sp.texts.eiffelTowersDown(towers)
            else -> "${sp.texts.longestRun}: ${DayInsights.distance(day.longestRun?.distance ?: 0.0, sp)}"
        }
    }

    /** Metres, sea to summit and ground to tip. */
    private const val EVEREST = 8849.0
    private const val EIFFEL_TOWER = 330.0

    /** The largest size from [from] down to [least] at which [s] is no wider than [wide]. */
    private fun fit(s: String, from: Double, least: Double, wide: Double, width: (String, Double) -> Double): Double {
        var z = from
        while (z > least && width(s, z) > wide) z -= 1
        return z
    }

    /** A long name goes on two lines before it gets small; words stay whole. */
    private fun title(s: String, wide: Double, width: (String, Double) -> Double): Pair<List<String>, Double> {
        val one = fit(s, 128.0, 40.0, wide, width)
        if (one >= 96) return listOf(s) to one
        val words = s.split(' ').filter { it.isNotEmpty() }
        val two = (1 until words.size).map { k -> listOf(words.take(k).joinToString(" "), words.drop(k).joinToString(" ")) }
            .map { l -> l to l.minOf { fit(it, 104.0, 40.0, wide, width) } }.maxByOrNull { it.second }
        return if (two != null && two.second > one) two else listOf(s) to one
    }

    /**
     * A stretch of the day on the picture: where it goes ([x], [y]), the ground under it ([floor]), its speed colours, where the
     * recording has a hole just before a point, and how far back it all is.
     */
    private class Stretch(val x: DoubleArray, val y: DoubleArray, val floor: DoubleArray, val band: IntArray, val hole: BooleanArray, val back: Double)

    /** Two fixes of a run further apart than this (metres) aren't joined: nobody skied that straight line. */
    private const val HOLE = 300.0

    /**
     * The day as a mountain: runs and lifts at their real heights, seen from the valley at an angle, each run standing on a
     * wall of light. Turned so that it fills the box, with the high parts at the back.
     */
    private fun mountain(day: DayInsights, left: Double, top: Double, right: Double, bottom: Double): List<ArtShape> {
        val pieces = day.pieces.filter { it.entry >= 0 && it.endIndex > it.startIndex }
        val step = max(1, pieces.sumOf { it.endIndex - it.startIndex } / 1500)
        val at = pieces.map { p -> (p.startIndex until p.endIndex step step).toList() + p.endIndex }
        val points = at.flatten()
        val box = BoundingBox.enclosing(points.map { day.points[it].coordinate }) ?: return emptyList()
        val metresEast = 111_320.0 * max(0.1, cos(box.center.latitude * PI / 180))
        fun east(i: Int) = (day.points[i].coordinate.longitude - box.center.longitude) * metresEast
        fun north(i: Int) = (day.points[i].coordinate.latitude - box.center.latitude) * 110_540.0
        fun high(i: Int) = if (day.hasAltitude) day.altitudes[i] else 0.0
        val low = points.minOf { high(it) }
        val climb = max(1.0, points.maxOf { high(it) } - low)
        val wide = right - left
        val tall = bottom - top

        // Which way to look: the largest picture, and rather one with the top of the mountain at the back.
        class View(val sin: Double, val cos: Double, val scale: Double, val lift: Double, val middle: Double, val near: Double, val worth: Double)
        val view = (0 until 24).map { k ->
            val s = sin(k * PI / 12)
            val c = cos(k * PI / 12)
            fun x(i: Int) = east(i) * c - north(i) * s
            fun back(i: Int) = (east(i) * s + north(i) * c) * TILT
            val x0 = points.minOf { x(it) }
            val x1 = points.maxOf { x(it) }
            val b0 = points.minOf { back(it) }
            val b1 = points.maxOf { back(it) }
            // A day on one short lift isn't blown up to the size of a valley.
            var scale = min(wide / max(400.0, x1 - x0), tall * .72 / max(1.0, b1 - b0))
            // Heights drawn larger than they are, as on any piste map, while there's room for them.
            var lift = min(3.0, (tall / scale - (b1 - b0)) / climb)
            if (lift < 1.2) { lift = 1.2; scale = min(scale, tall / (b1 - b0 + climb * lift)) }
            val middle = points.sumOf { back(it) } / points.size
            val uphill = points.sumOf { (back(it) - middle) * (high(it) - low - climb / 2) } / points.size / (max(1.0, b1 - b0) * climb)
            View(s, c, scale, lift, (x0 + x1) / 2, b0, scale * (x1 - x0) / wide + 4 * uphill)
        }.maxBy { it.worth }
        fun x(i: Int) = (left + right) / 2 + (east(i) * view.cos - north(i) * view.sin - view.middle) * view.scale
        fun back(i: Int) = ((east(i) * view.sin + north(i) * view.cos) * TILT - view.near) * view.scale
        // What's left of the box above it is shared out, so it stands in the middle.
        val spare = max(0.0, points.minOf { bottom - back(it) - (high(it) - low) * view.lift * view.scale } - top) / 2
        fun floor(i: Int) = bottom - spare - back(i)
        fun y(i: Int) = floor(i) - (high(i) - low) * view.lift * view.scale

        val bands = SpeedBands.bands(day.points, day.speedScale)
        fun stretch(i: List<Int>, lift: Boolean) = Stretch(calm(i) { x(it) }, calm(i) { y(it) }, calm(i) { floor(it) }, calmBands(i.map { bands[it] }),
            BooleanArray(i.size) { k -> !lift && k > 0 && day.points[i[k - 1]].coordinate.distanceTo(day.points[i[k]].coordinate) > HOLE }, i.sumOf { back(it) } / i.size)
        val lifts = pieces.indices.filter { pieces[it].lift }.map { stretch(at[it], true) }
        val runs = pieces.indices.filter { !pieces[it].lift }
        // One wall a run, however many slopes it took: two that meet would show a seam.
        val walls = runs.groupBy { pieces[it].entry }.values.map { parts -> stretch(parts.flatMap { at[it] }.distinct(), false) }
        val lines = runs.map { stretch(at[it], false) }
        // A long day has many lines: finer ones, so each can still be followed.
        val pen = if (walls.size > 8) 7.0 else 10.0
        val out = mutableListOf<ArtShape>()
        for (w in walls) out += ArtShape(line(w, w.floor), line = 0x5900D8CCL, width = 3.0)
        for (w in walls.sortedByDescending { it.back }) out += ArtShape(wall(w), fill = 0x7300D8CCL, fillEnd = 0x0D0091FFL, top = w.y.min(), bottom = w.floor.max())
        for (l in lifts) out += ArtShape(line(l, l.y), line = 0xB3FFFFFFL, width = 4.0)
        for (w in walls) out += ArtShape(line(w, w.y), line = 0x40FF8A1FL, width = pen * 3)
        // Later runs over earlier ones, each with a dark edge, like on the day's map.
        for (r in lines) {
            out += ArtShape(line(r, r.y), line = NIGHT, width = pen * 1.7)
            var from = 0
            for (i in 1..r.band.lastIndex) if (i == r.band.lastIndex || r.band[i] != r.band[from]) {
                out += ArtShape(line(r, r.y, from, i), line = SpeedBands.COLORS[r.band[from]], width = pen)
                from = i
            }
        }
        return out
    }

    /** How much of a way straight ahead is left when looking at the mountain from the valley. */
    private const val TILT = .42

    private fun line(r: Stretch, y: DoubleArray, from: Int = 0, to: Int = r.x.lastIndex) = (from..to).map { i ->
        ArtStep(if (i == from || r.hole[i]) ArtStep.MOVE else ArtStep.LINE, 0.0, 0.0, 0.0, 0.0, r.x[i], y[i])
    }

    /** From the run down to the ground. In slats that all turn the same way round, so where they overlap it's as light as elsewhere. */
    private fun wall(r: Stretch) = (1..r.x.lastIndex).filter { !r.hole[it] }.flatMap { i ->
        val (a, b) = if (r.x[i] >= r.x[i - 1]) i - 1 to i else i to i - 1
        outline(listOf(r.x[a] to r.y[a], r.x[b] to r.y[b], r.x[b] to r.floor[b], r.x[a] to r.floor[a]))
    }

    /** Each value leaning on its neighbours: GPS jitter isn't a zig-zag. The ends stay, so runs still meet their lifts. */
    private fun calm(at: List<Int>, value: (Int) -> Double) = DoubleArray(at.size) { k ->
        if (k == 0 || k == at.lastIndex) value(at[k]) else (value(at[k - 1]) + 2 * value(at[k]) + value(at[k + 1])) / 4
    }

    /** A colour lasts a few points at least, or the line looks like confetti. */
    private fun calmBands(raw: List<Int>): IntArray {
        val out = raw.map { it.coerceIn(0, SpeedBands.COUNT - 1) }.toIntArray()
        var from = 0
        for (i in 1..out.size) if (i == out.size || raw[i] != raw[from]) {
            if (from > 0 && i - from < 4) for (k in from until i) out[k] = out[from - 1]
            from = i
        }
        return out
    }

    private fun rect(l: Double, t: Double, r: Double, b: Double) = outline(listOf(l to t, r to t, r to b, l to b))

    private fun outline(p: List<Pair<Double, Double>>) = p.mapIndexed { i, (x, y) ->
        ArtStep(if (i == 0) ArtStep.MOVE else ArtStep.LINE, 0.0, 0.0, 0.0, 0.0, x, y)
    } + ArtStep(ArtStep.CLOSE, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0)

    /** Snow: a point drawn with a round pen. */
    private fun flake(x: Double, y: Double, size: Double) =
        ArtShape(listOf(ArtStep(ArtStep.MOVE, 0.0, 0.0, 0.0, 0.0, x, y), ArtStep(ArtStep.LINE, 0.0, 0.0, 0.0, 0.0, x + .1, y)), line = 0x47FFFFFFL, width = size * 2)
}
