package app.pistio.core.activity

import app.pistio.core.i18n.Speech
import app.pistio.core.map.ResortInfo
import app.pistio.core.map.ResortMap
import app.pistio.core.map.SkiAreaCatalog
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
import kotlin.random.Random

/** The app's fonts, by what the phones call them: Anton, Manrope Bold, Manrope SemiBold. */
enum class PictureFont { DISPLAY, BOLD, SEMIBOLD }

/** One line of words: [x] is its left end and [y] the line it stands on; [spacing] is the extra room after each letter. */
class PictureText(val text: String, val font: PictureFont, val size: Double, val x: Double, val y: Double, val color: Long, val spacing: Double = 0.0)

/** The whole picture, back to front: [shapes], then [texts], then the white Pistio logo in its box. */
class DayPictureArt(
    val shapes: List<ArtShape>, val texts: List<PictureText>,
    val logoX: Double, val logoY: Double, val logoWidth: Double, val logoHeight: Double,
)

/** How the day is drawn. The words and numbers around it stay the same. */
enum class DayPictureStyle {
    /** Its best runs as snowy mountains, with lifts and a skier. */
    CARTOON,
    /** The resort's own map, with what they skied on top. */
    MAP,
    /** The mountain they skied on, in 3D. */
    RELIEF,
    /** The descent in Eiffel Towers. */
    TOWERS,
    /** The slopes they skied, as the signs beside them. */
    SIGNS,
}

/**
 * The picture of a ski day that people share: where and when, a drawing of the day in one of the [DayPictureStyle]s, its numbers,
 * a line to smile about, and the Pistio logo. Laid out here once; the phones only draw it. [next] says what to show.
 *
 * What stays out of it: the top speed, the time of day, the skier's name and anything recorded away from the runs and lifts (the
 * way from the hotel).
 */
object DayPicture {
    /** 4:5: whole in an Instagram post and in a chat, and it fits a story. */
    const val WIDTH = 1080
    const val HEIGHT = 1350

    internal const val SIDE = 72.0
    internal const val WHITE = 0xFFFFFFFFL
    internal const val TEAL = 0xFF00D8CCL
    private const val QUIET = 0xFFB4C0D8L
    internal const val NIGHT = 0xFF020B22L
    /** The logo file's own shape. */
    private const val LOGO_SHAPE = 876.0 / 261.0

    /** A day without a run has nothing to show off. */
    fun has(day: DayInsights): Boolean = day.stats.runs > 0 && day.pieces.any { it.entry >= 0 && !it.lift && day.entries[it.entry].onTrack }

    /** The styles this day has enough for. */
    fun styles(day: DayInsights, map: ResortMap?): List<DayPictureStyle> = DayPictureStyle.entries.filter {
        when (it) {
            DayPictureStyle.CARTOON -> true
            DayPictureStyle.RELIEF -> day.hasAltitude && day.stats.verticalDescent >= 100
            DayPictureStyle.MAP -> map != null && DayPictureMap.shows(day, map)
            DayPictureStyle.TOWERS -> DayPictureBrags.times(DayBrag.EIFFEL_TOWERS, day) >= 2
            DayPictureStyle.SIGNS -> DayPictureSigns.slopes(day).size >= 3
        }
    }

    /**
     * What to show next, at random: every style has its turn before one comes back, never the same twice in a row, and other
     * numbers and another comparison each time. [seen] is what was shown so far, the latest last. [others] are the skier's
     * other days: what stands out against them, or against anyone's usual day, comes up more often.
     */
    fun next(day: DayInsights, map: ResortMap?, others: List<SkiDayStats>, seen: List<DayPictureLook>): DayPictureLook = next(day, map, others, seen, Random.Default)

    internal fun next(day: DayInsights, map: ResortMap?, others: List<SkiDayStats>, seen: List<DayPictureLook>, random: Random): DayPictureLook {
        // The very same picture again only when a small day has no other left.
        val tries = generateSequence { draw(day, map, others, seen, random) }.take(12).toList()
        return tries.firstOrNull { it !in seen } ?: tries.first()
    }

    private fun draw(day: DayInsights, map: ResortMap?, others: List<SkiDayStats>, seen: List<DayPictureLook>, random: Random): DayPictureLook {
        val all = styles(day, map)
        val last = seen.lastOrNull()
        val shown = seen.map { it.style }.filter { it in all }.let { it.takeLast(it.size % all.size) }
        val style = all.filter { it !in shown && it != last?.style }.ifEmpty { all.filter { it != last?.style } }.ifEmpty { all }.random(random)
        val brags = DayPictureBrags.all(day)
        return DayPictureLook(style, DayPictureNumbers.pick(day, others, random, style), when {
            style == DayPictureStyle.TOWERS -> DayBrag.EIFFEL_TOWERS
            brags.isEmpty() -> null
            else -> weighted(brags.filter { it != last?.brag }.ifEmpty { brags }, random) { it.weight }
        })
    }

    internal fun <T> weighted(from: List<T>, random: Random, weight: (T) -> Double): T {
        var at = random.nextDouble() * from.sumOf(weight)
        return from.firstOrNull { at -= weight(it); at < 0 } ?: from.last()
    }

    /**
     * Where the day was skied: the ski area with most of its runs in it, from the track alone, so no signal is needed. Never
     * the day's own name: one from another app is called "Day 13 - 2026/2027". [known]: the presets and downloaded areas; they win
     * over the [catalog]'s when both hold the runs, then the smaller area does. Null when it's in none: the date stands alone.
     */
    fun place(day: DayInsights, known: List<ResortInfo>, catalog: SkiAreaCatalog): String? {
        val skied = day.runs.flatMap { r -> (r.startIndex..r.endIndex step 10).map { day.points[it].coordinate } }
        if (skied.isEmpty()) return null
        val named = known.filter { !it.id.startsWith("area-") } // those are only "Ski area near you"
        val held = (named + catalog.near(skied[skied.size / 2], 30_000.0)).map { a -> a to skied.count { a.box.contains(it) } }
        val most = held.maxOfOrNull { it.second }?.takeIf { it > 0 } ?: return null
        val best = held.filter { it.second >= most * .95 }.map { it.first }
        return (best.filter { it in named }.ifEmpty { best }).minBy { a -> a.box.let { (it.maxLatitude - it.minLatitude) * (it.maxLongitude - it.minLongitude) } }.name
    }

    /** "Pistio Madonna di Campiglio.png": what the file is called where someone saves it. */
    fun fileName(place: String?): String {
        val clean = place.orEmpty().map { if (it.isLetterOrDigit() || it == '-') it else ' ' }.joinToString("").split(' ').filter { it.isNotEmpty() }
        return (listOf("Pistio") + clean).joinToString(" ").take(60).trim() + ".png"
    }

    /** [date] as the phone writes it; [measure] is how wide the phone draws a text at a size, without extra spacing. */
    fun art(day: DayInsights, map: ResortMap?, look: DayPictureLook, place: String?, date: String, sp: Speech, measure: (String, PictureFont, Double) -> Double): DayPictureArt {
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

        // One number as large as it goes, up to three more under it.
        val style = look.style
        val huge = DayPictureNumbers.words(look.numbers.first(), day, sp).first
        texts += PictureText(huge, PictureFont.DISPLAY, fit(huge, 200.0, 110.0, wide) { s, z -> measure(s, PictureFont.DISPLAY, z) }, SIDE - 4, NUMBERS, WHITE)
        // Kilometres skied speak for themselves; another number needs its name beside it.
        if (look.numbers.first() != DayNumber.SKIED) {
            val name = DayPictureNumbers.words(look.numbers.first(), day, sp).second.uppercase()
            val from = SIDE + measure(huge, PictureFont.DISPLAY, texts.last().size) + 28
            texts += PictureText(name, PictureFont.BOLD, fit(name, 34.0, 18.0, WIDTH - SIDE - from) { s, z -> width(s, PictureFont.BOLD, z, 1.5) }, from, NUMBERS, WHITE, 1.5)
        }
        val rest = look.numbers.drop(1).map { DayPictureNumbers.words(it, day, sp) }.map { (number, label) -> number to label.uppercase() }
        // Each as wide as it needs: "17" leaves its room to "2 h 11 min".
        var big = 76.0
        var small = 26.0
        fun widths() = rest.map { (number, label) -> max(measure(number, PictureFont.DISPLAY, big), width(label, PictureFont.BOLD, small, 1.5)) }
        while (rest.size > 1 && widths().sum() + 40 * (rest.size - 1) > wide && big > 44) { big -= 1; small = max(17.0, small - .35) }
        val gap = if (rest.size > 1) min(90.0, (wide - widths().sum()) / (rest.size - 1)) else 0.0
        var column = SIDE
        rest.zip(widths()).forEach { (words, w) ->
            texts += PictureText(words.first, PictureFont.DISPLAY, big, column, NUMBERS + 112, TEAL)
            texts += PictureText(words.second, PictureFont.BOLD, small, column, NUMBERS + 150, WHITE, 1.5)
            column += w + gap
        }
        // Something to smile about.
        look.brag?.let { DayPictureBrags.words(it, day, sp) }?.let { brag ->
            val z = fit(brag, 36.0, 20.0, wide) { s, z -> measure(s, PictureFont.BOLD, z) }
            texts += PictureText(brag, PictureFont.BOLD, z, SIDE, NUMBERS + 213, WHITE)
        }

        // Who made it.
        val logo = 84.0
        val site = "pistioapp.com"
        texts += PictureText(site, PictureFont.BOLD, 32.0, WIDTH - SIDE - measure(site, PictureFont.BOLD, 32.0), 1291.0, WHITE)

        val (drawing, words) = when (style) {
            DayPictureStyle.MAP -> DayPictureMap.draw(day, map, y + 36, measure)
            DayPictureStyle.RELIEF -> DayPictureRelief.draw(day, y + 50, measure)
            DayPictureStyle.TOWERS -> DayPictureTowers.draw(day, y + 50)
            DayPictureStyle.SIGNS -> DayPictureSigns.draw(day, y + 50, measure)
            DayPictureStyle.CARTOON -> mountains(day, y + 50, measure)
        }
        shapes += drawing
        texts += words
        return DayPictureArt(shapes, texts, SIDE, 1238.0, logo * LOGO_SHAPE, logo)
    }

    private const val NUMBERS = 984.0

    /** The largest size from [from] down to [least] at which [s] is no wider than [wide]. */
    internal fun fit(s: String, from: Double, least: Double, wide: Double, width: (String, Double) -> Double): Double {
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

    internal class Spot(val x: Double, val y: Double)

    /**
     * The day as a mountain range that anyone reads at a glance: a lift goes up a mountain, with its cabin, and a run comes
     * down from it in its slope's colour, at the heights they really had, in the day's order from left to right. A long day
     * shows its [MOUNTAINS] best runs. One skier, and a sign at the highest point.
     */
    private fun mountains(day: DayInsights, top: Double, measure: (String, PictureFont, Double) -> Double): Pair<List<ArtShape>, List<PictureText>> {
        // Every run with the lift that brought them to it.
        val rides = mutableListOf<List<Leg>>()
        var lift: Leg? = null
        for (e in day.entries.filter { it.onTrack }) when {
            e.isLift -> lift = leg(day, e)
            e.isRun && e.number > 0 -> { rides += listOfNotNull(lift, leg(day, e)); lift = null }
        }
        // The last one up, when they didn't ski down from it: it may be the day's highest point.
        lift?.let { rides += listOf(it) }
        fun peak(ride: List<Leg>) = ride.maxOf { it.heights.max() }
        val highest = rides.maxBy { peak(it) }
        val best = (listOf(highest) + rides.filter { it !== highest && !it.last().lift }.sortedByDescending { it.last().width }).take(MOUNTAINS)
        val legs = rides.filter { r -> best.any { it === r } }.flatten()
        val low = legs.minOf { it.heights.min() }
        val high = legs.maxOf { it.heights.max() }

        val shapes = mutableListOf<ArtShape>()
        val texts = mutableListOf<PictureText>()
        shapes += sky(top)

        val summit = top + 76
        val foot = GROUND - 50
        shapes += farAway(summit, foot)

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
            shapes += run(p, l.colors, 20.0, 12.0)
        }
        val sign = pairs.firstNotNullOf { (l, p) -> l.heights.indexOf(high).takeIf { it >= 0 }?.let { p[it] } }
        shapes += skier(pairs.filter { !it.first.lift }.map { it.second }, sign)
        shapes += underNumbers()

        if (day.stats.maxAltitude != null) sign("${high.roundToInt()} m", sign, measure).let { (post, words) -> shapes += post; texts += words }
        return shapes to texts
    }

    internal fun sky(top: Double): List<ArtShape> = listOf(
        ArtShape(rect(0.0, 0.0, WIDTH.toDouble(), HEIGHT.toDouble()), fill = NIGHT, fillEnd = 0xFF0A4BD8L, top = 0.0, bottom = GROUND - 60),
        ArtShape(rect(0.0, 0.0, WIDTH.toDouble(), GROUND), fill = 0x0000D8CCL, fillEnd = 0x8000D8CCL, top = top, bottom = GROUND),
    ) + (0 until 40).map { i -> flake((i * 733 + 90) % WIDTH + 0.0, (i * i * 97 + i * 31) % 420 + top, 2.0 + (i * 7) % 4) }

    /** Mountains far away, only for the look. */
    internal fun farAway(summit: Double, foot: Double): ArtShape {
        val far = listOf(-40 to .5, 90 to .22, 210 to .46, 340 to .1, 480 to .5, 600 to .28, 730 to .55, 880 to .16, 1000 to .42, 1120 to .25)
            .map { (x, down) -> x.toDouble() to summit + (foot - summit) * down } + listOf(1120.0 to GROUND, -40.0 to GROUND)
        return ArtShape(outline(far), fill = 0xFF5FA0F5L, fillEnd = 0xFF1450C8L, top = summit, bottom = GROUND)
    }

    /** The night the numbers stand on. */
    internal fun underNumbers() = ArtShape(rect(0.0, GROUND, WIDTH.toDouble(), HEIGHT.toDouble()), fill = NIGHT)

    /** A run: its slopes' colours on a white edge. */
    internal fun run(p: List<Spot>, colors: List<Long>, edge: Double, pen: Double): List<ArtShape> {
        val out = mutableListOf(ArtShape(line(p), line = WHITE, width = edge))
        var from = 0
        for (i in 1..p.lastIndex) if (i == p.lastIndex || colors[i] != colors[from]) {
            out += ArtShape(line(p.subList(from, i + 1)), line = colors[from], width = pen)
            from = i
        }
        return out
    }

    /** [words] on a sign over [at]. */
    internal fun sign(words: String, at: Spot, measure: (String, PictureFont, Double) -> Double): Pair<List<ArtShape>, PictureText> {
        val wide = measure(words, PictureFont.DISPLAY, 34.0)
        // Over its post also at the edge of the picture.
        val x = at.x.coerceIn(wide / 2 + 45, WIDTH - wide / 2 - 45)
        return listOf(
            ArtShape(line(listOf(at, Spot(at.x, at.y - 26))), line = WHITE, width = 4.0),
            ArtShape(line(listOf(Spot(x - wide / 2, at.y - 50), Spot(x + wide / 2, at.y - 50))), line = NIGHT, width = 50.0),
        ) to PictureText(words, PictureFont.DISPLAY, 34.0, x - wide / 2, at.y - 36, WHITE)
    }

    /** Where the mountains end and the numbers begin. */
    internal const val GROUND = 790.0
    private const val EDGE = 46.0

    /** As many as still look like mountains: with five steep ones it's a saw. */
    private const val MOUNTAINS = 3

    private fun leg(day: DayInsights, e: DayEntry): Leg {
        val far = max(1.0, e.distance)
        // On paper long runs would leave no room for short ones.
        if (e.isLift) return Leg(true, listOf(day.altitudes[e.startIndex], day.altitudes[e.endIndex]), listOf(0.0, 1.0), emptyList(), .6 * sqrt(far))
        val n = min(48, e.endIndex - e.startIndex)
        val at = (0..n).map { e.startIndex + (e.endIndex - e.startIndex) * it / max(1, n) }
        val colors = colors(day, e, at)
        var gone = 0.0
        val along = at.mapIndexed { k, i ->
            if (k > 0) gone += day.points[at[k - 1]].coordinate.distanceTo(day.points[i].coordinate)
            gone
        }
        // A run only goes down: a dip in the phone's altitude, or a lift it missed, isn't a hill on it.
        var lowest = Double.MAX_VALUE
        return Leg(false, at.map { i -> min(lowest, day.altitudes[i]).also { lowest = it } }, along.map { it / max(1.0, gone) }, colors, sqrt(far))
    }

    /** The slopes' colours at the day's points [at] of the run [e]; between slopes the last one goes on. */
    internal fun colors(day: DayInsights, e: DayEntry, at: List<Int>): List<Long> {
        val pieces = day.pieces.filter { !it.lift && it.startIndex <= e.endIndex && it.endIndex >= e.startIndex }
        var color = pieces.firstOrNull { it.color != DayInsights.UNMATCHED }?.color ?: BLUE
        return at.map { i ->
            pieces.firstOrNull { i in it.startIndex..it.endIndex && it.color != DayInsights.UNMATCHED }?.let { color = it.color }
            color
        }
    }

    private const val BLUE = 0xFF0045FBL

    /** A lift: its cable over the snow and, where there's room, a cabin on it. */
    internal fun cable(from: Spot, to: Spot): List<ArtShape> {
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
    internal fun skier(runs: List<List<Spot>>, sign: Spot): List<ArtShape> {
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

    internal fun line(p: List<Spot>) = p.mapIndexed { i, s -> ArtStep(if (i == 0) ArtStep.MOVE else ArtStep.LINE, 0.0, 0.0, 0.0, 0.0, s.x, s.y) }

    internal fun rect(l: Double, t: Double, r: Double, b: Double) = outline(listOf(l to t, r to t, r to b, l to b))

    internal fun outline(p: List<Pair<Double, Double>>) = p.mapIndexed { i, (x, y) ->
        ArtStep(if (i == 0) ArtStep.MOVE else ArtStep.LINE, 0.0, 0.0, 0.0, 0.0, x, y)
    } + ArtStep(ArtStep.CLOSE, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0)

    /** Snow: a point drawn with a round pen. */
    internal fun flake(x: Double, y: Double, size: Double) =
        ArtShape(listOf(ArtStep(ArtStep.MOVE, 0.0, 0.0, 0.0, 0.0, x, y), ArtStep(ArtStep.LINE, 0.0, 0.0, 0.0, 0.0, x + .1, y)), line = 0x47FFFFFFL, width = size * 2)
}
