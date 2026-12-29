package app.pistio.core.activity

import app.pistio.core.i18n.Speech
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.random.Random

/** One picture of a day: how it's drawn, its numbers (the first is the huge one) and what it compares to, if anything. */
data class DayPictureLook(val style: DayPictureStyle, val numbers: List<DayNumber>, val brag: DayBrag?)

/**
 * The numbers a day's picture can have. Never the top speed: nobody should ski faster for a post. [usual] is a good
 * ordinary day's, [least] is where a number is worth showing at all.
 */
enum class DayNumber(internal val usual: Double, internal val least: Double) {
    SKIED(22_000.0, 1.0),
    VERTICAL(3_500.0, 100.0),
    RUNS(10.0, 2.0),
    LONGEST_RUN(3_000.0, 500.0),
    BIGGEST_DROP(550.0, 100.0),
    LIFTS(10.0, 3.0),
    SLOPES(7.0, 3.0),
    TIME_ON_SKIS(2.3 * 3600, 1200.0),
    TOP(2_400.0, 1_000.0),
}

internal object DayPictureNumbers {
    /** Its value for the day; null when the recording can't say. */
    fun value(n: DayNumber, day: DayInsights): Double? = when (n) {
        DayNumber.LONGEST_RUN -> day.longestRun?.distance?.takeIf { day.stats.runs > 1 }
        DayNumber.BIGGEST_DROP -> if (day.hasAltitude && day.stats.runs > 1) day.runs.maxOfOrNull { it.vertical } else null
        DayNumber.SLOPES -> day.runs.flatMap { it.slopes }.filter { it.isNamed }.distinctBy { DayInsights.slopeKey(it) }.size.toDouble()
        else -> value(n, day.stats)
    }

    private fun value(n: DayNumber, s: SkiDayStats): Double? = when (n) {
        DayNumber.SKIED -> s.downhillDistance
        DayNumber.VERTICAL -> s.verticalDescent
        DayNumber.RUNS -> s.runs.toDouble()
        DayNumber.LIFTS -> s.liftRides.toDouble()
        DayNumber.TIME_ON_SKIS -> s.skiingTime
        DayNumber.TOP -> s.maxAltitude
        // Only the day's own page works these out.
        DayNumber.LONGEST_RUN, DayNumber.BIGGEST_DROP, DayNumber.SLOPES -> null
    }

    fun all(day: DayInsights): List<DayNumber> = DayNumber.entries.filter { n -> n == DayNumber.SKIED || (value(n, day) ?: 0.0) >= n.least }

    /**
     * How much a number stands out: against anyone's usual day and, once they have three other days, against their own.
     * Twice the usual comes up about six times as often; their best so far twice as often again.
     */
    fun weight(n: DayNumber, day: DayInsights, others: List<SkiDayStats>): Double {
        val v = value(n, day) ?: return 0.0
        val own = others.mapNotNull { value(n, it) }.filter { it > 0 }
        // Mountains are all about as high: only a little more counts there.
        val power = if (n == DayNumber.TOP) 5.0 else 2.6
        fun against(usual: Double) = (v / usual).pow(power).coerceIn(.08, 12.0)
        if (own.size < 3) return against(n.usual)
        return (against(n.usual) + against(own.average())) / 2 * if (v > own.max()) 2 else 1
    }

    /** The huge number, then three more. Their order below stays the same, whichever they are. */
    fun pick(day: DayInsights, others: List<SkiDayStats>, random: Random, style: DayPictureStyle): List<DayNumber> {
        // The highest point has its sign on the mountains already.
        val left = all(day).filter { it != DayNumber.TOP || style != DayPictureStyle.CARTOON && style != DayPictureStyle.RELIEF }.toMutableList()
        fun take(from: List<DayNumber>, more: (DayNumber) -> Double = { 1.0 }): DayNumber =
            DayPicture.weighted(from, random) { weight(it, day, others) * more(it) }.also { left -= it }
        // How far is what a ski day is about: huge unless a big descent or many runs stand out more.
        val huge = take(left.filter { it == DayNumber.SKIED || it == DayNumber.VERTICAL && day.stats.verticalDescent >= 1000 || it == DayNumber.RUNS && day.stats.runs >= 10 }) { if (it == DayNumber.SKIED) 3.0 else 1.0 }
        val rest = mutableListOf<DayNumber>()
        while (rest.size < 3 && left.isNotEmpty()) {
            // Runs and lifts say nearly the same.
            val open = left.filter { !(it == DayNumber.LIFTS && (huge == DayNumber.RUNS || DayNumber.RUNS in rest) || it == DayNumber.RUNS && DayNumber.LIFTS in rest) }
            if (open.isEmpty()) break
            rest += take(open)
        }
        return listOf(huge) + rest.sorted()
    }

    /** The number and what it's called. */
    fun words(n: DayNumber, day: DayInsights, sp: Speech): Pair<String, String> {
        val v = value(n, day) ?: 0.0
        return when (n) {
            DayNumber.SKIED -> DayInsights.distance(v, sp) to LogbookWords.stat(DayStat.DOWNHILL, sp)
            DayNumber.VERTICAL -> DayInsights.distance(v, sp) to LogbookWords.stat(DayStat.VERTICAL, sp)
            DayNumber.RUNS -> "${v.roundToInt()}" to LogbookWords.stat(DayStat.RUNS, sp)
            DayNumber.LONGEST_RUN -> DayInsights.distance(v, sp) to sp.texts.longestRun
            DayNumber.BIGGEST_DROP -> DayInsights.distance(v, sp) to sp.texts.biggestDrop
            DayNumber.LIFTS -> "${v.roundToInt()}" to LogbookWords.stat(DayStat.LIFTS, sp)
            DayNumber.SLOPES -> "${v.roundToInt()}" to sp.texts.slopesTitle
            DayNumber.TIME_ON_SKIS -> DayInsights.duration(v) to LogbookWords.stat(DayStat.SKIING, sp)
            DayNumber.TOP -> "${v.roundToInt()} m" to LogbookWords.stat(DayStat.MAX_ALTITUDE, sp)
        }
    }
}

/**
 * Something to smile about (Bogdan, 29 Dec 2026: "i love the x eifel towers, y everests"): the descent or the distance in things
 * everyone knows. [size] in metres; only ever true ones, and only from [from] of them.
 */
enum class DayBrag(internal val size: Double, internal val from: Int, internal val down: Boolean, internal val weight: Double) {
    /** Sea to summit. */
    EVERESTS(8_849.0, 1, true, 4.0),
    MONT_BLANC(4_806.0, 1, true, 1.5),
    /** Ground to tip. */
    EIFFEL_TOWERS(330.0, 2, true, 3.0),
    /** The clock tower, ground to tip. For small days: a big one has bigger things to compare to. */
    BIG_BENS(96.0, 2, true, 1.5),
    BURJ_KHALIFAS(828.0, 2, true, 1.5),
    MARATHON(42_195.0, 1, false, 2.5),
    /** The whole bridge. */
    GOLDEN_GATES(2_737.0, 2, false, 1.0),
    /** The usual 105 m. */
    FOOTBALL_PITCHES(105.0, 10, false, 1.0),
}

internal object DayPictureBrags {
    fun times(b: DayBrag, day: DayInsights): Int = ((if (b.down) day.stats.verticalDescent else day.stats.downhillDistance) / b.size).toInt()

    fun all(day: DayInsights): List<DayBrag> = DayBrag.entries.filter { b ->
        times(b, day) >= b.from && when (b) {
            // Two Mont Blancs are an Everest; "more than one" would undersell it.
            DayBrag.MONT_BLANC, DayBrag.MARATHON -> times(b, day) == 1
            DayBrag.BIG_BENS -> times(b, day) <= 12
            else -> true
        }
    }

    fun words(b: DayBrag, day: DayInsights, sp: Speech): String {
        val n = times(b, day)
        return when (b) {
            DayBrag.EVERESTS -> if (n == 1) sp.texts.moreThanAnEverest else sp.texts.everestsDown(n)
            DayBrag.MONT_BLANC -> sp.texts.moreThanAMontBlanc
            DayBrag.EIFFEL_TOWERS -> sp.texts.eiffelTowersDown(n)
            DayBrag.BIG_BENS -> sp.texts.bigBensDown(n)
            DayBrag.BURJ_KHALIFAS -> sp.texts.burjKhalifasDown(n)
            DayBrag.MARATHON -> sp.texts.moreThanAMarathon
            DayBrag.GOLDEN_GATES -> sp.texts.goldenGatesLong(n)
            DayBrag.FOOTBALL_PITCHES -> sp.texts.footballPitchesLong(n)
        }
    }
}
