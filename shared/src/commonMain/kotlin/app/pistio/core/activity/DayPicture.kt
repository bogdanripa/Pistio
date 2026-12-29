package app.pistio.core.activity

import app.pistio.core.i18n.Speech
import app.pistio.core.social.ArtShape
import app.pistio.core.social.ArtStep
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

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
 * The picture of a ski day that people share: where and when, the runs and lifts on the mountains they made, how far, how much down, how many runs, the longest one, a line to smile about, and the Pistio logo. Laid out here once; the phones only draw it.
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

        // Where, when.
        var y = 112.0
        if (place != null) texts += PictureText(date.uppercase(), PictureFont.BOLD, 32.0, SIDE, y, TEAL, 2.5)
        val (lines, size) = title((place ?: date).uppercase(), wide) { s, z -> measure(s, PictureFont.DISPLAY, z) }
        y += if (place != null) 24.0 else -40.0
        for (l in lines) {
            y += size * 1.12
            texts += PictureText(l, PictureFont.DISPLAY, size, SIDE, y, WHITE)
        }

        // How far, as large as it goes; under it how much down, how many runs and the longest one.
        val far = DayInsights.distance(day.stats.downhillDistance, sp)
        val huge = fit(far, 200.0, 110.0, wide) { s, z -> measure(s, PictureFont.DISPLAY, z) }
        texts += PictureText(far, PictureFont.DISPLAY, huge, SIDE - 4, NUMBERS, WHITE)
        val rest = listOfNotNull(
            DayInsights.distance(day.stats.verticalDescent, sp) to LogbookWords.stat(DayStat.VERTICAL, sp),
            "${day.stats.runs}" to LogbookWords.stat(DayStat.RUNS, sp),
            day.longestRun?.takeIf { day.stats.runs > 1 }?.let { DayInsights.distance(it.distance, sp) to sp.texts.longestRun },
        ).map { (number, label) -> number to label.uppercase() }
        val columns = listOf(0.0, wide * .36, wide * .64)
        fun room(i: Int) = (columns.getOrNull(i + 1) ?: wide) - columns[i] - if (i == columns.lastIndex) 0 else 20
        val big = rest.indices.minOf { i -> fit(rest[i].first, 76.0, 40.0, room(i)) { s, z -> measure(s, PictureFont.DISPLAY, z) } }
        val small = rest.indices.minOf { i -> fit(rest[i].second, 26.0, 15.0, room(i)) { s, z -> width(s, PictureFont.BOLD, z, 1.5) } }
        rest.forEachIndexed { i, (number, label) ->
            texts += PictureText(number, PictureFont.DISPLAY, big, SIDE + columns[i], NUMBERS + 112, TEAL)
            texts += PictureText(label, PictureFont.BOLD, small, SIDE + columns[i], NUMBERS + 150, WHITE, 1.5)
        }
        // Something to smile about.
        brag(day, sp)?.let { brag ->
            val z = fit(brag, 36.0, 20.0, wide) { s, z -> measure(s, PictureFont.BOLD, z) }
            texts += PictureText(brag, PictureFont.BOLD, z, SIDE, NUMBERS + 213, WHITE)
        }

        // Who made it.
        val logo = 84.0
        val site = "pistioapp.com"
        texts += PictureText(site, PictureFont.BOLD, 32.0, WIDTH - SIDE - measure(site, PictureFont.BOLD, 32.0), 1291.0, WHITE)

        val (mountains, summit) = mountains(day, y + 50, measure)
        shapes += mountains
        texts += summit
        return DayPictureArt(shapes, texts, SIDE, 1238.0, logo * LOGO_SHAPE, logo)
    }

    private const val NUMBERS = 984.0

    /** What the day's descent compares to; nothing for a short day. */
    private fun brag(day: DayInsights, sp: Speech): String? {
        val down = day.stats.verticalDescent
        val towers = (down / EIFFEL_TOWER).toInt()
        return when {
            down >= EVEREST -> sp.texts.moreThanAnEverest
            towers >= 2 -> sp.texts.eiffelTowersDown(towers)
            else -> null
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

    /** A run or a lift as it stands on the mountains: metres of altitude along it, and for a run the slopes' colours. */
    private class Leg(val lift: Boolean, val heights: List<Double>, val along: List<Double>, val colors: List<Long>, val width: Double)

    private class Spot(val x: Double, val y: Double)

    /**
     * The day as a mountain range that anyone reads at a glance: a lift goes up a mountain, with its cabin, and a run comes
     * down from it in its slope's colour, at the heights they really had, in the day's order from left to right. A long day
     * shows its [MOUNTAINS] best runs. One skier, and a sign at the highest point.
     */
    private fun mountains(day: DayInsights, top: Double, measure: (String, PictureFont, Double) -> Double): Pair<List<ArtShape>, List<PictureText>> {
        // Every run with the lift that brought them to it.
        val rides = mutableListOf<List<Leg>>()
        var lift: Leg? = null
        for (e in day.entries) when {
            e.isLift -> lift = leg(day, e)
            e.isRun && e.number > 0 -> { rides += listOfNotNull(lift, leg(day, e)); lift = null }
        }
        fun peak(ride: List<Leg>) = ride.maxOf { it.heights.max() }
        val highest = rides.maxBy { peak(it) }
        val best = (listOf(highest) + rides.filter { it !== highest }.sortedByDescending { it.last().width }).take(MOUNTAINS)
        val legs = rides.filter { r -> best.any { it === r } }.flatten()
        val low = legs.minOf { it.heights.min() }
        val high = legs.maxOf { it.heights.max() }

        val shapes = mutableListOf<ArtShape>()
        val texts = mutableListOf<PictureText>()
        shapes += ArtShape(rect(0.0, 0.0, WIDTH.toDouble(), HEIGHT.toDouble()), fill = NIGHT, fillEnd = 0xFF0A4BD8L, top = 0.0, bottom = GROUND - 60)
        shapes += ArtShape(rect(0.0, 0.0, WIDTH.toDouble(), GROUND), fill = 0x0000D8CCL, fillEnd = 0x8000D8CCL, top = top, bottom = GROUND)
        for (i in 0 until 40) shapes += flake((i * 733 + 90) % WIDTH + 0.0, (i * i * 97 + i * 31) % 420 + top, 2.0 + (i * 7) % 4)

        val summit = top + 76
        val foot = GROUND - 50
        // Mountains far away, only for the look.
        val far = listOf(-40 to .5, 90 to .22, 210 to .46, 340 to .1, 480 to .5, 600 to .28, 730 to .55, 880 to .16, 1000 to .42, 1120 to .25)
            .map { (x, down) -> x.toDouble() to summit + (foot - summit) * down } + listOf(1120.0 to GROUND, -40.0 to GROUND)
        shapes += ArtShape(outline(far), fill = 0xFF5FA0F5L, fillEnd = 0xFF1450C8L, top = summit, bottom = GROUND)

        fun y(h: Double) = foot - (h - low) / max(150.0, high - low) * (foot - summit)
        // Where the next leg starts at another height: a slope between them, not a cliff.
        val gaps = legs.indices.map { i -> if (i == 0) 0.0 else abs(legs[i].heights.first() - legs[i - 1].heights.last()).let { if (it < 40) 0.0 else min(20.0, .06 * it) } }
        val scale = (WIDTH - 2 * EDGE) / (legs.sumOf { it.width } + gaps.sum())
        var x = EDGE
        val drawn = legs.mapIndexed { n, l ->
            x += gaps[n] * scale
            l.heights.indices.map { Spot(x + l.along[it] * l.width * scale, y(l.heights[it])) }.also { x += l.width * scale }
        }
        val sides = listOf(Spot(-40.0, drawn.first().first().y + 30)) + drawn.flatten() + Spot(WIDTH + 40.0, drawn.last().last().y + 30)
        val ground = outline((sides + listOf(Spot(WIDTH + 40.0, HEIGHT + 0.0), Spot(-40.0, HEIGHT + 0.0))).map { it.x to it.y })
        shapes += ArtShape(ground, fill = WHITE, fillEnd = 0xFF6BA3FFL, top = summit, bottom = foot)
        shapes += ArtShape(ground, fill = NIGHT and 0xFFFFFFL, fillEnd = NIGHT, top = foot - (foot - summit) * .4, bottom = GROUND)

        val pairs = legs.zip(drawn)
        for ((l, p) in pairs) if (l.lift) shapes += cable(p.first(), p.last())
        for ((l, p) in pairs) if (!l.lift) {
            shapes += ArtShape(line(p), line = WHITE, width = 20.0)
            var from = 0
            for (i in 1..p.lastIndex) if (i == p.lastIndex || l.colors[i] != l.colors[from]) {
                shapes += ArtShape(line(p.subList(from, i + 1)), line = l.colors[from], width = 12.0)
                from = i
            }
        }
        val sign = pairs.firstNotNullOf { (l, p) -> l.heights.indexOf(high).takeIf { it >= 0 }?.let { p[it] } }
        shapes += skier(pairs.filter { !it.first.lift }.map { it.second }, sign)
        shapes += ArtShape(rect(0.0, GROUND, WIDTH.toDouble(), HEIGHT.toDouble()), fill = NIGHT, fillEnd = 0xFF020B22L, top = GROUND, bottom = HEIGHT.toDouble())

        // The highest point, on a sign over its summit.
        if (day.stats.maxAltitude != null) sign.let { at ->
            val words = "${high.roundToInt()} m"
            val wide = measure(words, PictureFont.DISPLAY, 34.0)
            val x = at.x.coerceIn(SIDE + wide / 2 + 16, WIDTH - SIDE - wide / 2 - 16)
            shapes += ArtShape(line(listOf(at, Spot(at.x, at.y - 26))), line = WHITE, width = 4.0)
            shapes += ArtShape(line(listOf(Spot(x - wide / 2, at.y - 50), Spot(x + wide / 2, at.y - 50))), line = NIGHT, width = 50.0)
            texts += PictureText(words, PictureFont.DISPLAY, 34.0, x - wide / 2, at.y - 36, WHITE)
        }
        return shapes to texts
    }

    /** Where the mountains end and the numbers begin. */
    private const val GROUND = 790.0
    private const val EDGE = 46.0

    /** As many as still look like mountains: with five steep ones it's a saw. */
    private const val MOUNTAINS = 3

    private fun leg(day: DayInsights, e: DayEntry): Leg {
        val far = max(1.0, e.distance)
        // On paper long runs would leave no room for short ones.
        if (e.isLift) return Leg(true, listOf(day.altitudes[e.startIndex], day.altitudes[e.endIndex]), listOf(0.0, 1.0), emptyList(), .6 * sqrt(far))
        val n = min(48, e.endIndex - e.startIndex)
        val at = (0..n).map { e.startIndex + (e.endIndex - e.startIndex) * it / max(1, n) }
        val pieces = day.pieces.filter { !it.lift && it.startIndex <= e.endIndex && it.endIndex >= e.startIndex }
        var color = pieces.firstOrNull { it.color != DayInsights.UNMATCHED }?.color ?: BLUE
        val colors = at.map { i ->
            pieces.firstOrNull { i in it.startIndex..it.endIndex && it.color != DayInsights.UNMATCHED }?.let { color = it.color }
            color
        }
        var gone = 0.0
        val along = at.mapIndexed { k, i ->
            if (k > 0) gone += day.points[at[k - 1]].coordinate.distanceTo(day.points[i].coordinate)
            gone
        }
        // A run only goes down: a dip in the phone's altitude, or a lift it missed, isn't a hill on it.
        var lowest = Double.MAX_VALUE
        return Leg(false, at.map { i -> min(lowest, day.altitudes[i]).also { lowest = it } }, along.map { it / max(1.0, gone) }, colors, sqrt(far))
    }

    private const val BLUE = 0xFF0045FBL

    /** A lift: its cable over the snow and, where there's room, a cabin on it. */
    private fun cable(from: Spot, to: Spot): List<ArtShape> {
        val a = Spot(from.x, from.y - 14)
        val b = Spot(to.x, to.y - 14)
        val out = mutableListOf(ArtShape(line(listOf(a, b)), line = NIGHT, width = 3.5))
        // It hangs between two posts, so it doesn't end in the air.
        for ((end, foot) in listOf(a to from, b to to)) out += ArtShape(line(listOf(Spot(end.x, end.y - 2), Spot(foot.x, foot.y + 12))), line = NIGHT, width = 8.0)
        if (hypot(b.x - a.x, b.y - a.y) < 110) return out
        val size = 1.1
        val x = a.x + (b.x - a.x) * .52
        val y = a.y + (b.y - a.y) * .52
        out += ArtShape(line(listOf(Spot(x, y), Spot(x, y + 16 * size))), line = NIGHT, width = 3.5)
        fun box(x0: Double, y0: Double, x1: Double, y1: Double, color: Long, pen: Double) = ArtShape(
            rect(x + x0 * size, y + y0 * size, x + x1 * size, y + y1 * size), fill = color, line = color, width = pen * size)
        out += box(-15.0, 22.0, 15.0, 44.0, NIGHT, 14.0)
        out += box(-13.0, 23.0, 13.0, 43.0, TEAL, 9.0)
        out += box(-10.0, 25.0, -4.0, 32.0, NIGHT, 5.0)
        out += box(4.0, 25.0, 10.0, 32.0, NIGHT, 5.0)
        return out
    }

    /** Someone skiing down one of the runs, where it's a good slope with room around it. */
    private fun skier(runs: List<List<Spot>>, sign: Spot): List<ArtShape> {
        fun steep(run: List<Spot>, i: Int): Double {
            val a = run[max(0, i - 3)]
            val b = run[min(run.lastIndex, i + 3)]
            return atan2(b.y - a.y, b.x - a.x)
        }
        fun fits(p: Spot) = p.x in 110.0..970.0 && p.y < GROUND - 60 && hypot(p.x - sign.x, p.y - sign.y) > 170
        val (run, i) = runs.flatMap { r -> (r.size / 5..r.size * 3 / 4).map { r to it } }
            .filter { (r, i) -> i <= r.lastIndex && fits(r[i]) }.minByOrNull { (r, i) -> abs(steep(r, i) - .5) } ?: return emptyList()
        val turn = steep(run, i)
        val k = 1.35
        // Forward is down the hill, up is away from the snow.
        fun at(forward: Double, up: Double): Spot {
            val f = forward * k
            val u = -(up * k + 10)
            return Spot(run[i].x + f * cos(turn) - u * sin(turn), run[i].y + f * sin(turn) + u * cos(turn))
        }
        fun limb(color: Long, pen: Double, vararg p: Spot) = ArtShape(line(p.toList()), line = color, width = pen * k)
        val body = listOf(
            listOf(at(-30.0, 1.0), at(34.0, 1.0), at(42.0, 7.0)) to 5.0,
            listOf(at(0.0, 4.0), at(10.0, 17.0), at(-5.0, 28.0)) to 10.0,
            listOf(at(-5.0, 28.0), at(12.0, 47.0)) to 15.0,
            listOf(at(9.0, 43.0), at(24.0, 33.0)) to 7.0,
            listOf(at(24.0, 33.0), at(-14.0, 12.0)) to 3.0,
            listOf(at(19.0, 61.0), at(19.1, 61.0)) to 17.0,
        )
        // A light edge first, so they stand out on snow, rock and sky.
        return body.map { (p, pen) -> limb(WHITE, pen + 5, *p.toTypedArray()) } +
            body.mapIndexed { n, (p, pen) -> limb(if (n == 2 || n == 3) SIGNAL else NIGHT, pen, *p.toTypedArray()) }
    }

    private const val SIGNAL = 0xFFFF4D2EL

    private fun line(p: List<Spot>) = p.mapIndexed { i, s -> ArtStep(if (i == 0) ArtStep.MOVE else ArtStep.LINE, 0.0, 0.0, 0.0, 0.0, s.x, s.y) }

    private fun rect(l: Double, t: Double, r: Double, b: Double) = outline(listOf(l to t, r to t, r to b, l to b))

    private fun outline(p: List<Pair<Double, Double>>) = p.mapIndexed { i, (x, y) ->
        ArtStep(if (i == 0) ArtStep.MOVE else ArtStep.LINE, 0.0, 0.0, 0.0, 0.0, x, y)
    } + ArtStep(ArtStep.CLOSE, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0)

    /** Snow: a point drawn with a round pen. */
    private fun flake(x: Double, y: Double, size: Double) =
        ArtShape(listOf(ArtStep(ArtStep.MOVE, 0.0, 0.0, 0.0, 0.0, x, y), ArtStep(ArtStep.LINE, 0.0, 0.0, 0.0, 0.0, x + .1, y)), line = 0x47FFFFFFL, width = size * 2)
}
