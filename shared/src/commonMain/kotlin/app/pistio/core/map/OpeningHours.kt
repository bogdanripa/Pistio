package app.pistio.core.map

import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate

/** One day's hours, in minutes after midnight: when the first and the last skier get on. */
data class DayHours(val opens: Int, val closes: Int) {
    /** "08:30–16:30". */
    val label: String get() = "${clock(opens)}–${clock(closes)}"

    companion object {
        fun clock(minutes: Int): String =
            "${(minutes / 60 % 24).toString().padStart(2, '0')}:${(minutes % 60).toString().padStart(2, '0')}"
    }
}

/**
 * Opening hours as OpenStreetMap writes them ("Mo-Su 08:30-16:30; PH open", "2026 Dec 25-2027 Apr 11 08:00-16:00"):
 * the part of that language lifts really use. Anything else reads as null, so a schedule is never half understood.
 */
class OpeningHours private constructor(private val rules: List<Rule>) {
    private class Season(val fromYear: Int?, val from: Int, val toYear: Int?, val to: Int) {
        operator fun contains(d: LocalDate): Boolean {
            val md = d.monthNumber * 100 + d.dayOfMonth
            if (fromYear != null && toYear != null) return d.year * 10_000 + md in (fromYear * 10_000 + from)..(toYear * 10_000 + to)
            return if (from <= to) md in from..to else md >= from || md <= to
        }
    }

    /** [hours] null: closed on those days. */
    private class Rule(val season: Season?, val days: Set<DayOfWeek>, val hours: DayHours?)

    /** What the schedule says about one day. */
    sealed interface Day {
        data class Open(val hours: DayHours) : Day
        data object Closed : Day
        /** Outside the dates it covers (last season's hours, a summer schedule). */
        data object Unknown : Day
    }

    fun on(date: LocalDate): Day {
        val now = rules.filter { it.season == null || date in it.season }
        if (now.isEmpty()) return Day.Unknown
        // A later rule replaces an earlier one for the days it names.
        val rule = now.lastOrNull { date.dayOfWeek in it.days } ?: return Day.Closed
        return rule.hours?.let { Day.Open(it) } ?: Day.Closed
    }

    companion object {
        private const val MONTH = "Jan|Feb|Mar|Apr|May|Jun|Jul|Aug|Sep|Oct|Nov|Dec"
        private const val DAY = "Mo|Tu|We|Th|Fr|Sa|Su|PH"
        private val months = MONTH.split('|')
        private val weekdays = DAY.split('|').dropLast(1)
        private val rule = Regex(
            """^(?:(?:(\d{4}) )?($MONTH)(?: (\d{1,2})(?!\d|:\d))?(?: ?- ?(?:(\d{4}) )?(?:($MONTH)(?: (\d{1,2})(?!\d|:\d))?|(\d{1,2})(?!\d|:\d)))?:? ?)?""" +
                """((?:$DAY)(?:-(?:$DAY))?(?: ?, ?(?:$DAY)(?:-(?:$DAY))?)*)? ?(.*)$""")
        private val span = Regex("""^(\d{1,2}):(\d{2}) ?- ?(\d{1,2}):(\d{2})$""")
        /** "Mo-Fr 09:00-16:00, Sa 09:00-17:00": a comma before a day starts a new rule. */
        private val nextRule = Regex(""";|(?<=:\d\d) ?,(?= ?(?:$DAY|$MONTH))""")
        /** Only open from here on: floodlit evenings, which say nothing about the day. */
        private const val EVENING = 16 * 60

        /** Null when there's no schedule in [text] that can be read whole. */
        fun parse(text: String?): OpeningHours? {
            val rules = (text ?: return null).split(nextRule).map { it.trim() }.filter { it.isNotEmpty() }
                .mapNotNull { one -> read(one).getOrElse { return null } }
            if (rules.none { it.hours != null } || rules.all { r -> r.hours == null || r.hours.opens >= EVENING }) return null
            return OpeningHours(rules)
        }

        /** Failure: not understood. Success(null): only about public holidays, which the phone doesn't know. */
        private fun read(text: String): Result<Rule?> {
            val unread = Result.failure<Rule?>(IllegalArgumentException(text))
            val g = rule.matchEntire(text)?.groupValues ?: return unread
            val season = if (g[2].isEmpty()) null else {
                val m1 = months.indexOf(g[2]) + 1
                val d1 = g[3].toIntOrNull()
                val single = g[5].isEmpty() && g[7].isEmpty()
                val m2 = if (g[5].isEmpty()) m1 else months.indexOf(g[5]) + 1
                val d2 = g[6].toIntOrNull() ?: g[7].toIntOrNull() ?: if (single) d1 ?: 31 else 31
                val y1 = g[1].toIntOrNull()
                Season(y1, m1 * 100 + (d1 ?: 1), y1?.let { g[4].toIntOrNull() ?: it }, m2 * 100 + d2)
            }
            val days = if (g[8].isEmpty()) DayOfWeek.entries.toSet() else g[8].split(',').flatMap { part ->
                val ends = part.trim().split('-').map { weekdays.indexOf(it) }
                when {
                    ends.size == 1 -> if (ends[0] < 0) emptyList() else listOf(ends[0])
                    ends.any { it < 0 } -> return unread
                    ends[0] <= ends[1] -> (ends[0]..ends[1]).toList()
                    else -> (ends[0]..6) + (0..ends[1])
                }
            }.map { DayOfWeek.entries[it] }.toSet()
            if (days.isEmpty()) return Result.success(null)
            val rest = g[9].trim()
            if (rest == "off" || rest == "closed") return Result.success(Rule(season, days, null))
            // A lunch break counts as open: the first start and the last end.
            val spans = rest.split(',').map { s ->
                val (h1, m1, h2, m2) = span.matchEntire(s.trim())?.destructured ?: return unread
                DayHours(h1.toInt() * 60 + m1.toInt(), h2.toInt() * 60 + m2.toInt())
            }
            val hours = DayHours(spans.minOf { it.opens }, spans.maxOf { it.closes })
            if (hours.opens >= hours.closes || hours.closes > 24 * 60) return unread
            return Result.success(Rule(season, days, hours))
        }
    }
}
