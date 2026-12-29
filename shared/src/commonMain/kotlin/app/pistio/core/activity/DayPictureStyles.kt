package app.pistio.core.activity

import app.pistio.core.BoundingBox
import app.pistio.core.Coordinate
import app.pistio.core.activity.DayPicture.GROUND
import app.pistio.core.activity.DayPicture.NIGHT
import app.pistio.core.activity.DayPicture.SIDE
import app.pistio.core.activity.DayPicture.Spot
import app.pistio.core.activity.DayPicture.WHITE
import app.pistio.core.activity.DayPicture.WIDTH
import app.pistio.core.activity.DayPicture.line
import app.pistio.core.activity.DayPicture.outline
import app.pistio.core.activity.DayPicture.rect
import app.pistio.core.map.MapWay
import app.pistio.core.map.PisteMapStyle
import app.pistio.core.map.ResortMap
import app.pistio.core.map.WayType
import app.pistio.core.social.ArtShape
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

// The drawings of DayPicture other than the cartoon mountains. Each fills the room between the place's name and the numbers.

private typealias Measure = (String, PictureFont, Double) -> Double
private typealias Drawing = Pair<List<ArtShape>, List<PictureText>>

/** What people rode: only runs and lifts, never the way from the hotel. */
private fun ridden(day: DayInsights) = day.entries.filter { (it.isLift || it.isRun && it.number > 0) && it.endIndex > it.startIndex }

/** At most [most] of an entry's points, its ends among them. */
private fun some(e: DayEntry, most: Int): List<Int> {
    val n = min(most, e.endIndex - e.startIndex)
    return (0..n).map { e.startIndex + (e.endIndex - e.startIndex) * it / n }
}

/** Each lift once, however often they took it: where it starts and ends. */
private fun liftsOnce(day: DayInsights): List<DayEntry> {
    val out = mutableListOf<DayEntry>()
    fun at(i: Int) = day.points[i].coordinate
    for (l in ridden(day).filter { it.isLift }) if (out.none { o ->
            if (l.way != null && o.way != null) l.way.id == o.way.id
            else at(o.startIndex).distanceTo(at(l.startIndex)) < 150 && at(o.endIndex).distanceTo(at(l.endIndex)) < 150
        }) out += l
    return out
}

private const val CREDIT = "© OpenStreetMap contributors"

private fun credit(measure: Measure, color: Long): PictureText =
    PictureText(CREDIT, PictureFont.SEMIBOLD, 20.0, WIDTH - 24 - measure(CREDIT, PictureFont.SEMIBOLD, 20.0), GROUND - 14, color)

/** The resort's piste map, quiet, and on it in full colour the lifts they took and the runs they skied. */
internal object DayPictureMap {
    fun shows(day: DayInsights, map: ResortMap): Boolean {
        val box = map.boundingBox?.expanded(500.0) ?: return false
        val ends = ridden(day).flatMap { listOf(it.startIndex, it.endIndex) }
        return ends.isNotEmpty() && ends.count { box.contains(day.points[it].coordinate) } * 10 >= ends.size * 9
    }

    fun draw(day: DayInsights, map: ResortMap?, top: Double, measure: Measure): Drawing {
        val shapes = mutableListOf<ArtShape>()
        val texts = mutableListOf<PictureText>()
        val rides = ridden(day)
        val box = BoundingBox.enclosing(rides.flatMap { some(it, 60) }.map { day.points[it].coordinate })!!
        val middle = box.center
        val east = 111_320.0 * max(.1, cos(middle.latitude * PI / 180))
        // A day on one short slope isn't blown up to the size of a valley.
        val scale = min((WIDTH - 180) / max(900.0, (box.maxLongitude - box.minLongitude) * east), (GROUND - top - 130) / max(500.0, (box.maxLatitude - box.minLatitude) * 110_540.0))
        fun spot(c: Coordinate) = Spot(WIDTH / 2 + (c.longitude - middle.longitude) * east * scale, (top + GROUND) / 2 - (c.latitude - middle.latitude) * 110_540.0 * scale)
        fun seen(p: Spot) = p.x in -80.0..WIDTH + 80.0 && p.y in top - 80..GROUND + 80

        shapes += ArtShape(rect(0.0, 0.0, WIDTH.toDouble(), GROUND), fill = 0xFFF6FAFFL, fillEnd = 0xFFD3E4FBL, top = top, bottom = GROUND)
        val ways = map?.ways?.values?.filter { !it.closedForGood && it.type != WayType.CONNECTOR && it.geometry.size > 1 }.orEmpty()
            .map { it to it.geometry.map(::spot) }.filter { (_, p) -> p.any(::seen) }
        for ((w, p) in ways.sortedBy { PisteMapStyle.drawOrder(it.first.signedDifficulty) }) if (!w.isLift)
            shapes += ArtShape(line(p), line = (PisteMapStyle.pisteColor(w.signedDifficulty) and 0xFFFFFFL) or 0x66000000L, width = 6.0)
        for ((w, p) in ways) if (w.isLift) shapes += ArtShape(line(p), line = 0x8017171CL, width = 2.5)

        val lifts = liftsOnce(day).map { it to listOf(spot(day.points[it.startIndex].coordinate), spot(day.points[it.endIndex].coordinate)) }
        for ((_, p) in lifts) shapes += ArtShape(line(p), line = NIGHT, width = 6.0)
        val runs = rides.filter { it.isRun }.map { e -> some(e, 160).let { at -> at.map { spot(day.points[it].coordinate) } to DayPicture.colors(day, e, at) } }
        // All edges first, so runs that cross don't cut each other.
        for ((p, _) in runs) shapes += ArtShape(line(p), line = WHITE, width = 19.0)
        for ((p, colors) in runs) shapes += DayPicture.run(p, colors, 0.0, 11.0).drop(1)
        for ((_, p) in lifts) shapes += DayPicture.cable(p[0], p[1]).drop(3)

        // Numbers of the slopes and names of the lifts, where there's room for them.
        class Taken(val x: Double, val y: Double, val w: Double, val h: Double)
        val taken = mutableListOf<Taken>()
        for ((_, p) in lifts) taken += Taken((p[0].x + p[1].x) / 2, (p[0].y + p[1].y) / 2 + 20, 60.0, 70.0)
        fun free(x: Double, y: Double, w: Double, h: Double) = x - w / 2 > 16 && x + w / 2 < WIDTH - 16 && y - h / 2 > top + 40 && y + h / 2 < GROUND - 44 &&
            taken.none { abs(it.x - x) < (it.w + w) / 2 + 6 && abs(it.y - y) < (it.h + h) / 2 + 6 }
        for (e in rides.filter { it.isRun }.sortedByDescending { it.distance }) for (w in e.slopes.distinctBy { it.ref }) {
            val ref = w.ref?.trim()?.takeIf { it.length in 1..4 } ?: continue
            if (texts.any { it.text == ref }) continue
            val at = day.pieces.filter { !it.lift && it.way?.id == w.id && it.path.size > 2 }.maxByOrNull { it.path.size }?.let { it.path[it.path.size / 2] } ?: continue
            val p = spot(at)
            if (!free(p.x, p.y, 48.0, 48.0)) continue
            taken += Taken(p.x, p.y, 48.0, 48.0)
            shapes += dot(p, 48.0, WHITE)
            shapes += dot(p, 40.0, PisteMapStyle.pisteColor(w.signedDifficulty))
            val size = DayPicture.fit(ref, 25.0, 12.0, 32.0) { s, z -> measure(s, PictureFont.BOLD, z) }
            texts += PictureText(ref, PictureFont.BOLD, size, p.x - measure(ref, PictureFont.BOLD, size) / 2, p.y + size * .36, WHITE)
        }
        for ((e, p) in lifts.sortedByDescending { it.first.distance }.take(8)) {
            val name = e.way?.name?.trim()?.takeIf { it.length in 2..22 } ?: continue
            if (texts.any { it.text == name }) continue
            val wide = measure(name, PictureFont.BOLD, 24.0) + 28
            val (x, y) = listOf(p[1].x to p[1].y - 34, p[1].x to p[1].y + 34, p[0].x to p[0].y + 34, p[0].x to p[0].y - 34)
                .map { (x, y) -> x.coerceIn(wide / 2 + 20, WIDTH - wide / 2 - 20) to y }
                // Never on a run: it would read as the run's name.
                .firstOrNull { (x, y) -> free(x, y, wide, 40.0) && runs.none { (r, _) -> r.any { abs(it.x - x) < wide / 2 + 14 && abs(it.y - y) < 34 } } } ?: continue
            taken += Taken(x, y, wide, 40.0)
            shapes += ArtShape(line(listOf(Spot(x - wide / 2 + 20, y), Spot(x + wide / 2 - 20, y))), line = NIGHT, width = 40.0)
            texts += PictureText(name, PictureFont.BOLD, 24.0, x - wide / 2 + 14, y + 8.5, WHITE)
        }

        // Night above and below, so the map lies between the name and the numbers.
        shapes += ArtShape(rect(0.0, 0.0, WIDTH.toDouble(), top), fill = NIGHT, fillEnd = 0xFF062A78L, top = 0.0, bottom = top)
        shapes += DayPicture.underNumbers()
        texts += credit(measure, 0xFF33456BL).also { t -> shapes += ArtShape(line(listOf(Spot(t.x + 4, t.y - 7), Spot(WIDTH - 28.0, t.y - 7))), line = 0xE6E4EEFCL, width = 28.0) }
        return shapes to texts
    }

    private fun dot(at: Spot, size: Double, color: Long) = ArtShape(line(listOf(at, Spot(at.x + .1, at.y))), line = color, width = size)
}

/**
 * The mountain in 3D: snow over the heights the phone measured on runs and lifts, falling away where they never were, with trees
 * lower down. Its best runs lie on it; what's behind a ridge is hidden, as it would be.
 */
internal object DayPictureRelief {
    private const val COLS = 108
    private const val ROWS = 60
    /** As many as can be told apart on the snow. */
    private const val RUNS = 5

    private class Fix(val x: Double, val y: Double, val h: Double)

    fun draw(day: DayInsights, top: Double, measure: Measure): Drawing {
        val all = ridden(day)
        val rides = all.filter { it.isRun }.sortedByDescending { it.distance }.take(RUNS)
        // The lifts that took them up to these runs.
        val up = rides.mapNotNull { r -> all.getOrNull(all.indexOf(r) - 1)?.takeIf { it.isLift } }
        val once = liftsOnce(day)
        // The one to the day's highest point first, also when they didn't ski down from it.
        val highest = all.filter { it.isLift }.maxByOrNull { max(day.altitudes[it.startIndex], day.altitudes[it.endIndex]) }
        val lifts = (listOfNotNull(highest) + once.filter { l -> up.any { it === l || l.way != null && it.way?.id == l.way.id } }.sortedByDescending { it.distance })
            .distinctBy { it.way?.id ?: "${it.startIndex}" }.take(3)
        val shown = rides + lifts
        val at = shown.associateWith { e -> some(e, if (e.isLift) 24 else 110) }
        val box = BoundingBox.enclosing(at.values.flatten().map { day.points[it].coordinate })!!
        val metresEast = 111_320.0 * max(.1, cos(box.center.latitude * PI / 180))
        fun fix(i: Int) = Fix((day.points[i].coordinate.longitude - box.center.longitude) * metresEast, (day.points[i].coordinate.latitude - box.center.latitude) * 110_540.0, day.altitudes[i])
        val fixes = at.values.flatten().map(::fix)
        val low = fixes.minOf { it.h }
        val high = fixes.maxOf { it.h }
        val climb = max(150.0, high - low)

        // Seen from the side where the mountain rises away from us, and rather wide than deep.
        val turn = (0 until 24).map { it * PI / 12 }.maxBy { t ->
            val depth = fixes.map { it.x * sin(t) + it.y * cos(t) }
            val across = fixes.map { it.x * cos(t) - it.y * sin(t) }
            val mean = depth.average()
            val span = max(1.0, depth.max() - depth.min())
            fixes.indices.sumOf { (depth[it] - mean) * (fixes[it].h - (low + high) / 2) } / fixes.size / (span * climb) * 6 + min(3.0, (across.max() - across.min()) / span) * .4
        }
        fun turned(f: Fix) = Fix(f.x * cos(turn) - f.y * sin(turn), f.x * sin(turn) + f.y * cos(turn), f.h)
        val track = fixes.map(::turned)
        val wide = max(900.0, track.maxOf { it.x } - track.minOf { it.x })
        val midX = (track.maxOf { it.x } + track.minOf { it.x }) / 2
        val foot = GROUND - 20
        val summit = top + 84
        // The runs take most of the width; the snow goes on past both edges of the picture.
        val scale = (WIDTH - 230) / wide
        val halfX = (WIDTH / 2 + 30) / scale
        val deepest = max(track.maxOf { it.y } - track.minOf { it.y }, wide * .3)
        val y0 = track.minOf { it.y } - wide * .14
        val y1 = track.minOf { it.y } + deepest + wide * .14
        val fall = wide * .3

        // The snow between the fixes: near ones count most, and away from all of them it falls to the valley.
        val height = Array(ROWS + 1) { r ->
            DoubleArray(COLS + 1) { c ->
                val x = midX - halfX + 2 * halfX * c / COLS
                val y = y0 + (y1 - y0) * r / ROWS
                var sum = 0.0
                var weight = 0.0
                var nearest = Double.MAX_VALUE
                for (f in track) {
                    val d = (f.x - x) * (f.x - x) + (f.y - y) * (f.y - y)
                    nearest = min(nearest, d)
                    val w = 1 / (d + wide * wide * .0004).let { it * it }
                    sum += w * f.h
                    weight += w
                }
                val away = max(0.0, sqrt(nearest) - wide * .03)
                // Ridges and hollows where nobody measured any.
                val rough = (sin(x / wide * 23 + y / wide * 9) + sin(y / wide * 31 - x / wide * 14)) * min(1.0, away / (wide * .1))
                max(low - climb * .1, sum / weight - away / fall * climb * .55) + rough * climb * .035
            }
        }
        /** The snow's own height at a place, so a run lies on it. */
        fun snow(x: Double, y: Double): Double {
            val c = ((x - midX + halfX) / (2 * halfX) * COLS).coerceIn(0.0, COLS - .001)
            val r = ((y - y0) / (y1 - y0) * ROWS).coerceIn(0.0, ROWS - .001)
            val (i, j) = c.toInt() to r.toInt()
            val (u, v) = c - i to r - j
            return (height[j][i] * (1 - u) + height[j][i + 1] * u) * (1 - v) + (height[j + 1][i] * (1 - u) + height[j + 1][i + 1] * u) * v
        }

        // How steeply we look down: a deep mountain is seen flatter, so that its heights have room too.
        val tilt = ((foot - summit) * .5 / ((y1 - y0) * scale)).coerceIn(.16, .6)
        val base = low - climb * .1
        fun back(y: Double) = foot - (y - y0) * tilt * scale
        var lift = 3.0
        while (lift > .3 && track.any { back(it.y) - (it.h - base) * scale * lift < summit }) lift -= .05
        fun spot(x: Double, y: Double, h: Double) = Spot(WIDTH / 2 + (x - midX) * scale, back(y) - (h - base) * scale * lift)
        val grid = Array(ROWS + 1) { r -> Array(COLS + 1) { c -> spot(midX - halfX + 2 * halfX * c / COLS, y0 + (y1 - y0) * r / ROWS, height[r][c]) } }

        val shapes = DayPicture.sky(top).toMutableList()
        val texts = mutableListOf<PictureText>()
        shapes += DayPicture.farAway(summit + 30, foot)
        val cell = 2 * halfX / COLS
        val deep = (y1 - y0) / ROWS
        val steep = climb / wide * 2.2
        // Light from the left: snow in the sun is white, in the shade blue. Blended with the cells around, or each would show as a square.
        var tone = Array(ROWS) { r ->
            DoubleArray(COLS) { c ->
                val across = (height[r][c + 1] + height[r + 1][c + 1] - height[r][c] - height[r + 1][c]) / 2 / cell / steep
                val away = (height[r + 1][c] + height[r + 1][c + 1] - height[r][c] - height[r][c + 1]) / 2 / deep / steep
                (.62 + across * .5 + away * .12).coerceIn(0.0, 1.0)
            }
        }
        repeat(3) {
            val from = tone
            tone = Array(ROWS) { r -> DoubleArray(COLS) { c -> (max(0, c - 3)..min(COLS - 1, c + 3)).let { near -> near.sumOf { from[r][it] } / near.count() } } }
            val rows = tone
            tone = Array(ROWS) { r -> DoubleArray(COLS) { c -> (max(0, r - 3)..min(ROWS - 1, r + 3)).let { near -> near.sumOf { rows[it][c] } / near.count() } } }
        }
        for (r in ROWS - 1 downTo 0) for (c in 0 until COLS) {
            val color = mix(0xFF4C86E8L, WHITE, tone[r][c])
            shapes += ArtShape(outline(listOf(grid[r + 1][c], grid[r + 1][c + 1], grid[r][c + 1], grid[r][c]).map { it.x to it.y }), fill = color, line = color, width = 1.0)
            // A tree here and there, low down and off the runs.
            val dice = abs(c * 7919 + r * 104_729 + c * r * 31) % 100
            val x = midX - halfX + cell * (c + .5)
            val y = y0 + deep * (r + .5)
            if (dice < 5 && height[r][c] < low + climb * .4 && track.none { hypot(it.x - x, it.y - y) < wide * .035 }) shapes += tree(spot(x, y, height[r][c]), 17.0 + dice)
        }
        // The slope goes on down to us.
        shapes += ArtShape(outline(grid[0].map { it.x to it.y } + listOf(WIDTH + 40.0 to GROUND, -40.0 to GROUND)), fill = 0xFFDCE8FDL, fillEnd = 0xFF6BA3FFL, top = foot - 120, bottom = GROUND)
        // Night comes up from the valley, where the numbers are.
        shapes += ArtShape(rect(0.0, GROUND - 90, WIDTH.toDouble(), GROUND), fill = NIGHT and 0xFFFFFFL, fillEnd = NIGHT, top = GROUND - 90, bottom = GROUND)

        /** Whether a nearer ridge stands in front of [p], which is [y] deep. */
        fun hidden(p: Spot, y: Double): Boolean {
            val c = ((p.x - grid[0][0].x) / (grid[0][COLS].x - grid[0][0].x) * COLS).roundToInt().coerceIn(0, COLS)
            return (0..ROWS).any { r -> y0 + deep * r < y - deep * 1.5 && grid[r][c].y < p.y - 9 }
        }
        fun rotated(i: Int) = turned(fix(i))
        val runs = rides.flatMap { e ->
            val points = at.getValue(e)
            val colors = DayPicture.colors(day, e, points)
            val raw = points.map(::rotated)
            val spots = raw.indices.map { i ->
                val near = raw.subList(max(0, i - 1), min(raw.size, i + 2))
                val x = near.sumOf { it.x } / near.size
                val y = near.sumOf { it.y } / near.size
                spot(x, y, snow(x, y)) to y
            }
            // The stretches in sight; one that's hidden for a moment only stays whole.
            val sight = spots.map { (p, y) -> !hidden(p, y) }
            val open = sight.indices.map { i -> sight[i] || (max(0, i - 4)..i).any { sight[it] } && (i..min(sight.lastIndex, i + 4)).any { sight[it] } }
            val out = mutableListOf<Pair<List<Spot>, List<Long>>>()
            var from = -1
            for (i in 0..open.size) if (i < open.size && open[i]) { if (from < 0) from = i } else if (from >= 0) {
                if (i - from > 5) out += spots.subList(from, i).map { it.first } to colors.subList(from, i)
                from = -1
            }
            out
        }
        for ((p, _) in runs) shapes += ArtShape(line(p), line = WHITE, width = 19.0)
        for ((p, colors) in runs) shapes += DayPicture.run(p, colors, 0.0, 11.0).drop(1)
        for (l in lifts) shapes += listOf(l.startIndex, l.endIndex).map { i -> rotated(i).let { f -> spot(f.x, f.y, snow(f.x, f.y)) } }.let { DayPicture.cable(it[0], it[1]) }
        // Where two heights were measured at one spot the snow lies between them: the sign goes on the summit one sees.
        val peak = track.filter { it.h >= high - climb * .1 }.maxBy { snow(it.x, it.y) }.let { spot(it.x, it.y, snow(it.x, it.y)) }
        shapes += DayPicture.skier(runs.map { it.first }, peak)
        shapes += DayPicture.underNumbers()
        DayPicture.sign("${high.roundToInt()} m", peak, measure).let { (post, words) -> shapes += post; texts += words }
        return shapes to texts
    }

    private fun tree(at: Spot, size: Double) = listOf(
        ArtShape(outline(listOf(at.x - size * .42 to at.y, at.x to at.y - size * 1.5, at.x + size * .42 to at.y)), fill = 0xFF0B5C63L),
        ArtShape(outline(listOf(at.x - size * .2 to at.y - size * .78, at.x to at.y - size * 1.5, at.x + size * .2 to at.y - size * .78)), fill = 0xFFE9F3FFL),
    )

    private fun mix(a: Long, b: Long, t: Double): Long {
        fun part(shift: Int) = (((a shr shift) and 0xFF) + (((b shr shift) and 0xFF) - ((a shr shift) and 0xFF)) * t).roundToInt().toLong() shl shift
        return part(24) or part(16) or part(8) or part(0)
    }
}

/** The descent as that many Eiffel Towers in the snow. */
internal object DayPictureTowers {
    fun draw(day: DayInsights, top: Double): Drawing {
        val shapes = DayPicture.sky(top).toMutableList()
        val foot = GROUND - 50
        shapes += DayPicture.farAway(top + 120, foot)
        val towers = DayPictureBrags.times(DayBrag.EIFFEL_TOWERS, day).coerceIn(1, 60)
        val wide = WIDTH - 2 * SIDE
        // The number of rows that makes them largest; rows stand behind each other, up a snowy hill.
        fun size(rows: Int) = min((foot - top - 60) / (1 + (rows - 1) * .72), wide / ceil(towers / rows.toDouble()) / .5)
        val rows = (1..5).maxBy { size(it) }
        val tall = min(size(rows), 400.0)
        val each = ceil(towers / rows.toDouble()).toInt()
        for (r in rows - 1 downTo 0) {
            val y = foot - r * tall * .72
            shapes += ArtShape(outline(listOf(-40.0 to y - 26, WIDTH * .3 to y - 34, WIDTH * .7 to y - 14, WIDTH + 40.0 to y - 30, WIDTH + 40.0 to GROUND, -40.0 to GROUND)),
                fill = if (r % 2 == 0) WHITE else 0xFFDCE9FFL, fillEnd = 0xFF5C97F7L, top = y - 34, bottom = y + tall * .8)
            // The short row, if any, is the one at the back.
            val here = if (r == rows - 1) towers - each * (rows - 1) else each
            val step = min(wide / each, tall * .62)
            for (k in 0 until here) shapes += tower(WIDTH / 2 + (k - (here - 1) / 2.0) * step, y, tall)
        }
        shapes += ArtShape(rect(0.0, foot - 30, WIDTH.toDouble(), GROUND), fill = NIGHT and 0xFFFFFFL, fillEnd = NIGHT, top = foot, bottom = GROUND)
        shapes += DayPicture.underNumbers()
        return shapes to emptyList()
    }

    private fun tower(x: Double, foot: Double, tall: Double): List<ArtShape> {
        // Half its width at each height, both as parts of how tall it is.
        val side = listOf(0.0 to .19, .1 to .145, .19 to .105, .2 to .105, .38 to .058, .4 to .058, .6 to .03, .87 to .014, .88 to .022, .92 to .02, .93 to .006, 1.0 to .003)
        val left = side.map { (h, w) -> x - w * tall to foot - h * tall }
        val right = side.reversed().map { (h, w) -> x + w * tall to foot - h * tall }
        // The arch between its feet, and the gap above the first floor.
        val arch = (0..8).map { k -> (k * PI / 8).let { a -> x + cos(a) * .1 * tall to foot - sin(a) * .115 * tall } }
        val gap = listOf(x - .05 * tall to foot - .215 * tall, x to foot - .355 * tall, x + .05 * tall to foot - .215 * tall)
        fun bar(h: Double, w: Double) = ArtShape(line(listOf(Spot(x - w * tall, foot - h * tall), Spot(x + w * tall, foot - h * tall))), line = 0xFFFFB454L, width = max(2.0, tall * .014))
        return listOf(
            ArtShape(outline(right.reversed().take(1) + left + right.take(right.size - 1)), fill = 0xFFFFC45CL, fillEnd = 0xFFE2631EL, top = foot - tall, bottom = foot),
            ArtShape(outline(arch), fill = 0xFFEAF2FFL), ArtShape(outline(gap), fill = 0xFF1D5BD0L), bar(.195, .115), bar(.39, .066),
        )
    }
}

/** The slopes they skied, as the round signs that stand beside them in the snow. */
internal object DayPictureSigns {
    private const val MOST = 8

    /** Slopes with a number, the ones skied most first. */
    fun slopes(day: DayInsights): List<Pair<MapWay, Int>> = day.runs.flatMap { r -> r.slopes.distinctBy { it.ref } }
        .filter { it.ref?.trim()?.length in 1..4 }.groupBy { it.ref!!.trim() to it.signedDifficulty }.values
        .map { it.maxBy { w -> w.name?.length ?: 0 } to it.size }.sortedByDescending { it.second }

    fun draw(day: DayInsights, top: Double, measure: Measure): Drawing {
        val shapes = DayPicture.sky(top).toMutableList()
        val texts = mutableListOf<PictureText>()
        val foot = GROUND - 40
        shapes += DayPicture.farAway(top + 60, foot)
        val slopes = slopes(day).take(MOST)
        val rows = if (slopes.size > 4) 2 else 1
        val each = ceil(slopes.size / rows.toDouble()).toInt()
        val step = (WIDTH - 2 * SIDE + 40) / each
        val size = min(step * .74, (foot - top) / rows * .56)
        slopes.chunked(each).forEachIndexed { r, row ->
            val y = top + (foot - top) * (r + 1) / rows
            // A snowy hill for each row to stand on.
            shapes += ArtShape(outline(listOf(-40.0 to y - 34, WIDTH * .35 to y - 52, WIDTH * .72 to y - 28, WIDTH + 40.0 to y - 46, WIDTH + 40.0 to GROUND, -40.0 to GROUND)),
                fill = WHITE, fillEnd = 0xFF6BA3FFL, top = y - 52, bottom = y + 160)
            row.forEachIndexed { k, (w, times) ->
                val x = WIDTH / 2 + (k - (row.size - 1) / 2.0) * step
                val at = Spot(x, y - 34 - size * .78 - (k % 2) * 12)
                shapes += ArtShape(line(listOf(at, Spot(x, y - 18))), line = NIGHT, width = 12.0)
                shapes += ArtShape(line(listOf(at, Spot(x + .1, at.y))), line = NIGHT, width = size + 8)
                shapes += ArtShape(line(listOf(at, Spot(x + .1, at.y))), line = WHITE, width = size)
                shapes += ArtShape(line(listOf(at, Spot(x + .1, at.y))), line = PisteMapStyle.pisteColor(w.signedDifficulty), width = size * .87)
                val ref = w.ref!!.trim()
                val z = DayPicture.fit(ref, size * .5, 14.0, size * .66) { s, z -> measure(s, PictureFont.DISPLAY, z) }
                texts += PictureText(ref, PictureFont.DISPLAY, z, x - measure(ref, PictureFont.DISPLAY, z) / 2, at.y + z * .43, WHITE)
                if (times > 1) {
                    val c = Spot(x + size * .4, at.y - size * .4)
                    val words = "$times×"
                    shapes += ArtShape(line(listOf(c, Spot(c.x + .1, c.y))), line = NIGHT, width = 54.0)
                    texts += PictureText(words, PictureFont.BOLD, 25.0, c.x - measure(words, PictureFont.BOLD, 25.0) / 2, c.y + 9, DayPicture.TEAL)
                }
            }
        }
        shapes += ArtShape(rect(0.0, foot - 20, WIDTH.toDouble(), GROUND), fill = NIGHT and 0xFFFFFFL, fillEnd = NIGHT, top = foot - 20, bottom = GROUND)
        shapes += DayPicture.underNumbers()
        texts += credit(measure, 0x99FFFFFFL)
        return shapes to texts
    }
}
