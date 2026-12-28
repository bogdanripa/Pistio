package app.pistio.core.social

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** What the picture on the shake screen shows. */
enum class ShakeMoment {
    /** How it works: both shake, then each phone shows the other person. A few rounds, then it rests. */
    SHOW,
    /** This phone was shaken and is looking for the other one: they keep shaking, nobody is found yet. */
    LOOKING,
    /** They are friends: each phone shows the other person. */
    FRIENDS,
    /** Nothing to shake now: two phones, still. */
    REST,
}

/** One step of an outline: 'M' and 'L' use x, y; 'C' uses all six; 'Z' closes. */
class ArtStep(val kind: Int, val x1: Double, val y1: Double, val x2: Double, val y2: Double, val x: Double, val y: Double) {
    companion object { const val MOVE = 0; const val LINE = 1; const val CURVE = 2; const val CLOSE = 3 }
}

/** An outline with its colours (0xAARRGGBB, 0 = none). [fillEnd]: the fill turns into it from [top] to [bottom]. */
class ArtShape(
    val steps: List<ArtStep>, val fill: Long = 0, val line: Long = 0, val width: Double = 0.0,
    val fillEnd: Long = 0, val top: Double = 0.0, val bottom: Double = 0.0,
)

/** Shapes that always move together, cut to [clip] when there is one. Never changes, so a phone prepares it once, by [id]. */
class ArtLayer(val id: Int, val shapes: List<ArtShape>, val clip: List<ArtStep>? = null)

/** A layer placed for one moment: x' = a·x + c·y + tx, y' = b·x + d·y + ty. */
class ArtPiece(
    val layer: ArtLayer, val a: Double, val b: Double, val c: Double, val d: Double, val tx: Double, val ty: Double, val alpha: Double,
)

/**
 * The animated picture on the shake screen: two people shake their phones, each at their own speed, and find each other.
 * Drawn here once for both phones; they only put the pieces on the screen, from back to front.
 *
 * The picture is [WIDTH] by [HEIGHT]. Its sky, mountains and snow go on past its sides and its top, so it also fills
 * a wider space, or one that starts under the clock.
 */
object ShakeArt {
    const val WIDTH = 1200.0
    const val HEIGHT = 960.0
    /** One round of [ShakeMoment.SHOW], in seconds, and how many it plays: nothing moves for ever on a forgotten screen. */
    const val ROUND = 3.3
    const val ROUNDS = 10
    const val FRAMES_PER_SECOND = 30

    /** False once nothing changes any more: the phone can stop drawing. */
    fun moves(moment: ShakeMoment, seconds: Double): Boolean = when (moment) {
        ShakeMoment.SHOW -> seconds < ROUND * ROUNDS
        ShakeMoment.LOOKING -> true
        ShakeMoment.FRIENDS -> seconds < ROUND
        ShakeMoment.REST -> false
    }

    /** The whole picture [seconds] after [moment] began. [still]: for who asked their phone for less motion. */
    fun pieces(moment: ShakeMoment, seconds: Double, still: Boolean = false): List<ArtPiece> {
        val at = if (moves(moment, seconds)) seconds else if (moment == ShakeMoment.FRIENDS) ROUND else 0.0
        val round = at % ROUND
        val scene = when {
            still && (moment == ShakeMoment.SHOW || moment == ShakeMoment.LOOKING) -> Scene(MID_SHAKE, 1.0, 0.0, -1.0, 0.0)
            still && moment == ShakeMoment.FRIENDS -> Scene(0.0, 0.0, 1.0, -1.0, 0.0)
            moment == ShakeMoment.SHOW -> Scene(round, ease(.05, .35, round) * (1 - ease(1.5, FOUND_AT + .05, round)),
                if (round > FOUND_AT) pop((round - FOUND_AT) / .32) * (1 - ease(2.95, 3.15, round)) else 0.0,
                (round - FOUND_AT) / BURST_SECONDS, round / ROUND)
            moment == ShakeMoment.LOOKING -> Scene(at, ease(0.0, .3, at), 0.0, -1.0, round / ROUND)
            moment == ShakeMoment.FRIENDS -> Scene(0.0, 0.0, pop(at / .32), at / BURST_SECONDS, round / ROUND)
            else -> Scene(0.0, 0.0, 0.0, -1.0, 0.0)
        }
        val out = ArrayList<ArtPiece>(120)
        out.add(piece(backdrop, Place.NONE))
        for (i in 0 until FLAKES) {
            // Each flake falls once through the picture a round (every third one hangs still), so the rounds join up.
            val fall = if (i % 3 == 0) 0.0 else scene.snow
            val x = (i * 367) % 1800 - 300 + 14 * sin(2 * PI * scene.snow + i)
            val y = ((i * 211) % 1150 + 1150 * fall) % 1150 - 170
            out.add(piece(flake, Place.NONE.move(x, y).scale(3.0 + (i * 7) % 5), .75))
        }
        arm(out, scene, left)
        arm(out, scene, right)
        return out
    }

    /**
     * [t] drives the shaking, [shake] is how hard (0..1), [found] how far the friend's picture has come up,
     * [burst] how far the sparks have flown (outside 0..1: none), [snow] how far the snow fell.
     */
    private class Scene(val t: Double, val shake: Double, val found: Double, val burst: Double, val snow: Double)

    /** One person: which way they swing, how fast (Hz), where in the swing they start, how far, and what they wear. */
    private class Person(val mirrored: Boolean, val hz: Double, val start: Double, val reach: Double, val look: Look) {
        val way get() = if (mirrored) -1 else 1
        fun wave(t: Double) = 2 * PI * hz * t + start
    }

    private fun arm(out: MutableList<ArtPiece>, s: Scene, p: Person) {
        val l = p.look
        val base = (if (p.mirrored) Place(-1.0, 0.0, 0.0, 1.0, WIDTH, 0.0) else Place.NONE).move(262.0, 455.0).scale(1.24).turn(-1.0)
        val swing = sin(p.wave(s.t))
        // Beside the phone while it swings away from there.
        val near = .5 + p.way * .5 * swing
        if (s.shake > .05) {
            out.add(piece(arcNear, base, (.45 + .55 * near) * s.shake))
            out.add(piece(arcFar, base, (.2 + .7 * near) * s.shake))
            out.add(piece(l.trail, hand(base, s, p, s.t - .034), .2 * s.shake))
            out.add(piece(l.trail, hand(base, s, p, s.t - .017), .32 * s.shake))
        }
        if (s.burst > 0 && s.burst < 1) {
            val far = 1 - (1 - s.burst) * (1 - s.burst) * (1 - s.burst)
            for (i in 0 until 12) out.add(piece(sparks[i % sparks.size],
                base.move(4.0, -100.0).turn(i * 30.0 + 15).move(70 + 75 * far, 0.0).scale(1 - s.burst)))
        }
        val hand = hand(base, s, p, s.t)
        val sleeve = forearm(base, s, p, s.t).move(WRIST_X, WRIST_Y).turn(17.0)
        out.add(piece(l.sleeve, sleeve))
        out.add(piece(l.sleeveEdge, sleeve))
        out.add(piece(l.handBehind, hand))
        out.add(piece(phone, hand))
        val open = s.found.coerceIn(0.0, 1.0)
        if (open < 1) out.add(piece(shakeIcon, hand.move(0.0, -98.0).scale(1.12 * (1 + .07 * swing * s.shake) * (1 - open))))
        if (s.found > 0) {
            // The friend's colour opens like a circle; the screen's edge cuts it, so it's a whole screen at the end.
            if (open < 1) out.add(piece(l.friendScreenOpening[min((open * OPENING).toInt(), OPENING - 1)], hand))
            else out.add(piece(l.friendScreen, hand))
            val friend = hand.move(0.0, -101.0).scale(s.found * .92)
            out.add(piece(face, friend))
            // The tick reads the right way round on the mirrored phone too.
            out.add(piece(tick, friend.move(40.0, 30.0).let { if (p.mirrored) it.flip() else it }))
        }
        out.add(piece(l.handInFront, hand))
        out.add(piece(l.cuff, hand.move(WRIST_X, WRIST_Y).turn(17.0)))
        out.add(piece(l.fingers, hand))
    }

    private fun forearm(base: Place, s: Scene, p: Person, t: Double): Place {
        val swing = sin(p.wave(t))
        return base.move(0.0, -10 * s.shake * abs(swing)).turnAt(p.way * p.reach * 4 * s.shake * swing, -110.0, 520.0)
    }

    /** The wrist follows the arm a moment later. */
    private fun hand(base: Place, s: Scene, p: Person, t: Double): Place =
        forearm(base, s, p, t).turnAt(p.way * p.reach * 10.5 * s.shake * sin(p.wave(t) - .75), WRIST_X, WRIST_Y)

    private const val WRIST_X = -12.0
    private const val WRIST_Y = 190.0
    private const val FOUND_AT = 1.75
    private const val BURST_SECONDS = .75
    private const val FLAKES = 50
    private const val OPENING = 8
    /** A moment when both phones are tilted, with the lines beside them: it says "shake" without moving. */
    private const val MID_SHAKE = .86

    private fun ease(from: Double, to: Double, x: Double): Double {
        val u = ((x - from) / (to - from)).coerceIn(0.0, 1.0)
        return u * u * (3 - 2 * u)
    }

    /** Up to 1, a little past it, and back. */
    private fun pop(x: Double): Double {
        val u = x.coerceIn(0.0, 1.0) - 1
        return max(0.0, 1 + 3.2 * u * u * u + 2.2 * u * u)
    }

    // ---- Where things are ----

    private class Place(val a: Double, val b: Double, val c: Double, val d: Double, val x: Double, val y: Double) {
        fun move(dx: Double, dy: Double) = Place(a, b, c, d, a * dx + c * dy + x, b * dx + d * dy + y)
        fun scale(k: Double) = Place(a * k, b * k, c * k, d * k, x, y)
        fun flip() = Place(-a, -b, c, d, x, y)
        fun turn(degrees: Double): Place {
            val r = degrees * PI / 180
            return Place(a * cos(r) + c * sin(r), b * cos(r) + d * sin(r), c * cos(r) - a * sin(r), d * cos(r) - b * sin(r), x, y)
        }
        fun turnAt(degrees: Double, px: Double, py: Double) = move(px, py).turn(degrees).move(-px, -py)
        companion object { val NONE = Place(1.0, 0.0, 0.0, 1.0, 0.0, 0.0) }
    }

    private fun List<ArtStep>.placed(p: Place) = map {
        fun x(x: Double, y: Double) = p.a * x + p.c * y + p.x
        fun y(x: Double, y: Double) = p.b * x + p.d * y + p.y
        ArtStep(it.kind, x(it.x1, it.y1), y(it.x1, it.y1), x(it.x2, it.y2), y(it.x2, it.y2), x(it.x, it.y), y(it.x, it.y))
    }

    private fun piece(layer: ArtLayer, p: Place, alpha: Double = 1.0) = ArtPiece(layer, p.a, p.b, p.c, p.d, p.x, p.y, alpha)

    // ---- What things look like ----

    private const val NIGHT = 0xFF020B22
    private const val NAVY = 0xFF051840
    private const val BLUE = 0xFF0045FB
    private const val TEAL = 0xFF00D8CC
    private const val SIGNAL = 0xFFFF4D2E
    private const val YELLOW = 0xFFFFC93C
    private const val WHITE = 0xFFFFFFFF
    private const val EDGE = 6.0

    // Before the first outline: Kotlin sets these up from top to bottom.
    private val token = Regex("[A-Z]|-?\\d+(\\.\\d+)?(E-?\\d+)?")
    private var ids = 0
    private fun layer(vararg shapes: ArtShape, clip: String? = null) = ArtLayer(ids++, shapes.toList(), clip?.let(::outline))
    private fun area(path: String, fill: Long, edge: Boolean = false) =
        ArtShape(outline(path), fill, if (edge) NIGHT else 0, if (edge) EDGE else 0.0)
    private fun stroke(path: String, width: Double, color: Long) = ArtShape(outline(path), 0, color, width)

    private fun box(x: Double, y: Double, w: Double, h: Double, r: Double): String {
        val k = r * .4477
        val right = x + w; val low = y + h
        return "M${x + r} ${y}L${right - r} ${y}C${right - k} $y $right ${y + k} $right ${y + r}L$right ${low - r}" +
            "C$right ${low - k} ${right - k} $low ${right - r} ${low}L${x + r} ${low}C${x + k} $low $x ${low - k} $x ${low - r}" +
            "L$x ${y + r}C$x ${y + k} ${x + k} $y ${x + r} ${y}Z"
    }
    private fun disc(x: Double, y: Double, r: Double) = box(x - r, y - r, 2 * r, 2 * r, r)

    private val SCREEN = box(-66.0, -183.0, 132.0, 329.0, 19.0)
    private val PHONE = box(-79.0, -196.0, 158.0, 355.0, 31.0)
    private const val SLEEVE = "M-70 62C-84 200-96 400-100 640H112C104 400 92 200 74 62Z"
    private const val PALM = "M-104 100C-104 146-92 180-66 214L38 208C52 190 40 178 8 172-32 162-54 136-60 100Z"
    private const val THUMB = "M-82 104C-92 60-84 28-52-6"
    private const val CUFF = "M-64-6C-67 16-75 44-82 74Q0 104 86 74C78 44 71 16 68-6Q0 16-64-6Z"

    private val backdrop = layer(
        ArtShape(outline("M-2400-2000H3600V960H-2400Z"), NAVY, fillEnd = BLUE, top = 0.0, bottom = HEIGHT),
        // The same slant as in the picture, longer: 5 down for every 12 across.
        area("M-1200 830 2400-670V-560L-1200 940Z", 0x290091FF),
        area("M-1200 980 2400-520V-490L-1200 1010Z", 0x4D00D8CC),
        area("M-1200 960-560 560-180 900 0 790 190 600 330 720 600 400 870 720 1010 590 1200 780 1420 620 1800 960Z", 0xFF1B5BE8),
        area("M600 400 870 720 1010 590 1200 780 1420 620 1800 960H660L700 780 610 640Z", 0xFF1348C8),
        area("M600 400 701 520 662 508 640 548 604 512 572 556 545 518 499 520Z", WHITE),
        area("M600 400 701 520 662 508 640 548 612 520Z", 0xFFBFD4F5),
    )
    private val flake = layer(area(disc(0.0, 0.0, 1.0), WHITE))
    private val arcNear = layer(stroke("M-122-150Q-146-104-142-52", 10.0, WHITE))
    private val arcFar = layer(stroke("M-152-128Q-168-96-166-62", 8.0, WHITE))
    private val sparks = listOf(TEAL, WHITE, SIGNAL, YELLOW).map { layer(stroke("M0 0H34", 13.0, it)) }
    private val phone = layer(
        ArtShape(outline(PHONE), NIGHT, 0xFF8FA6D8, 5.0),
        ArtShape(outline(SCREEN), 0xFF0A2F9E, fillEnd = BLUE, top = -183.0, bottom = 146.0),
        area("M-66 60 66-20V6L-66 86Z", 0x12FFFFFF),
        area(NOTCH, NIGHT),
    )
    private val shakeIcon = layer(
        // Two small phones, leaning apart.
        ArtShape(outline(box(-13.0, -25.0, 26.0, 50.0, 6.0)).placed(Place.NONE.move(-20.0, 0.0).turn(-14.0)), SIGNAL),
        ArtShape(outline(box(-13.0, -25.0, 26.0, 50.0, 6.0)).placed(Place.NONE.move(20.0, 0.0).turn(14.0)), TEAL),
        stroke("M-46-20Q-55 0-46 20", 6.0, WHITE), stroke("M46-20Q55 0 46 20", 6.0, WHITE),
    )
    private val face = layer(
        area(disc(0.0, -34.0, 25.0), WHITE), area("M-46 44C-46 8-24-2 0-2 24-2 46 8 46 44Q46 50 40 50H-40Q-46 50-46 44Z", WHITE),
    )
    private val tick = layer(area(disc(0.0, 0.0, 25.0), NIGHT), stroke("M-10 1-3 8 11-7", 7.0, WHITE))

    private const val NOTCH = "M-12-174H12Q17-174 17-169 17-164 12-164H-12Q-17-164-17-169-17-174-12-174Z"

    /** Someone's glove and jacket, and the friend their phone shows. */
    private class Look(glove: Long, dark: Long, light: Long, jacket: Long, shade: Long, stripe: Long, stripe2: Long, friend: Long) {
        val trail = layer(area(PHONE, glove))
        val sleeve = layer(
            area(SLEEVE, jacket), area("M34 66C54 200 66 400 72 640H109C101 400 89 200 71 66Z", shade),
            area("M-79 150Q0 178 82 150L85 186Q0 214-83 186Z", stripe), area("M-84 200Q0 228 87 200L88 214Q0 242-85 214Z", stripe2),
            clip = SLEEVE,
        )
        val sleeveEdge = layer(stroke(SLEEVE, EDGE, NIGHT), stroke("M-68 112Q-40 124-18 120", EDGE, shade),
            stroke("M68 262Q40 278 14 274", EDGE, shade), stroke("M-82 300Q-50 316-26 312", EDGE, shade))
        val handBehind = layer(area("M-92 60C-104 120-88 170-66 206L48 214C84 180 100 130 98 40L80-40H-60Z", dark, edge = true))
        val friendScreen = layer(area(SCREEN, friend), area(NOTCH, NIGHT))
        val friendScreenOpening = (1..OPENING).map { layer(area(disc(0.0, -98.0, 260.0 * it / OPENING), friend), area(NOTCH, NIGHT), clip = SCREEN) }
        val handInFront = layer(
            ArtShape(outline(PALM), NIGHT, NIGHT, 12.0), stroke(THUMB, 56.0, NIGHT), area(PALM, glove), stroke(THUMB, 44.0, glove),
            stroke("M-90 74C-94 48-86 28-66 2", 7.0, light), stroke("M-92 116Q-78 122-66 114", 5.0, dark),
            stroke("M-52 160Q-26 182 8 188", 5.0, dark),
        )
        val cuff = layer(area(CUFF, glove, edge = true), area("M-70 22Q0 48 73 22L78 46Q0 74-76 46Z", NIGHT),
            ArtShape(outline(box(-22.0, 29.0, 42.0, 28.0, 7.0)), light, NIGHT, 5.0))
        val fingers = layer(*listOf(-18 to 33, 25 to 36, 68 to 35, 109 to 29).flatMapIndexed { i, (y, w) ->
            val finger = "M92 ${y + 6}Q76 $y ${if (i == 3) 61 else 56} ${y + 2}"
            listOf(stroke(finger, w + 12.0, NIGHT), stroke(finger, w.toDouble(), glove), stroke("M88 ${y - 6}Q76 ${y - 9} 62 ${y - 8}", EDGE, light))
        }.toTypedArray())
    }

    // After every colour and shape above: they are used here.
    private val left = Person(false, 3.9, 0.0, .8, Look(SIGNAL, 0xFFC9301A, 0xFFFF8268, 0xFFF3F6FB, 0xFFC3D0E6, SIGNAL, NAVY, TEAL))
    private val right = Person(true, 2.7, .9, .95, Look(TEAL, 0xFF009C9B, 0xFF7DF3EA, YELLOW, 0xFFE09A12, NAVY, WHITE, SIGNAL))

    // ---- Outlines, written the short SVG way (M L H V C Q Z, all absolute) ----

    internal fun outline(path: String): List<ArtStep> {
        val parts = token.findAll(path).map { it.value }.toList()
        val out = ArrayList<ArtStep>()
        var i = 0; var x = 0.0; var y = 0.0; var kind = 'M'
        fun next() = parts[i++].toDouble()
        fun go(step: Int, x1: Double, y1: Double, x2: Double, y2: Double, nx: Double, ny: Double) {
            out.add(ArtStep(step, x1, y1, x2, y2, nx, ny)); x = nx; y = ny
        }
        while (i < parts.size) {
            if (parts[i][0].isLetter()) kind = parts[i++][0]
            when (kind) {
                'M' -> { val nx = next(); val ny = next(); go(ArtStep.MOVE, 0.0, 0.0, 0.0, 0.0, nx, ny); kind = 'L' }
                'L' -> { val nx = next(); val ny = next(); go(ArtStep.LINE, 0.0, 0.0, 0.0, 0.0, nx, ny) }
                'H' -> go(ArtStep.LINE, 0.0, 0.0, 0.0, 0.0, next(), y)
                'V' -> go(ArtStep.LINE, 0.0, 0.0, 0.0, 0.0, x, next())
                'C' -> { val n = List(6) { next() }; go(ArtStep.CURVE, n[0], n[1], n[2], n[3], n[4], n[5]) }
                'Q' -> {
                    val n = List(4) { next() }
                    go(ArtStep.CURVE, x + (n[0] - x) * 2 / 3, y + (n[1] - y) * 2 / 3, n[2] + (n[0] - n[2]) * 2 / 3, n[3] + (n[1] - n[3]) * 2 / 3, n[2], n[3])
                }
                'Z' -> out.add(ArtStep(ArtStep.CLOSE, 0.0, 0.0, 0.0, 0.0, x, y))
                else -> error("unknown step $kind in $path")
            }
        }
        return out
    }
}
