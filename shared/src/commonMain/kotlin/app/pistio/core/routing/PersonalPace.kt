package app.pistio.core.routing

import app.pistio.core.activity.SkiDayStats

/**
 * Times from how fast *you* ski, not just your level. Your recorded days give a typical (median) moving speed on
 * slopes; the router's cruising speed moves toward it the more you've skied, so ETAs fit you after a day
 * or two instead of being right only for the "average intermediate".
 */
object PersonalPace {
    /** Below this much recorded skiing the level's speed stands. */
    const val MIN_SKIING_SECONDS = 15 * 60.0
    /** At this much skiing your own speed counts for half; more pulls further toward it. */
    const val HALF_WEIGHT_SECONDS = 2 * 3600.0
    /** The moving speed includes no stops; the cruising speed allows for turns and short pauses. */
    const val MOVING_TO_CRUISING = 0.85

    /** Your typical moving speed on slopes (m/s) over [days] ([SkiDayStats.combine]), or null when there's too little to go on. */
    fun observed(days: List<SkiDayStats>): Double? {
        val all = SkiDayStats.combine(days)
        if (all.skiingTime < MIN_SKIING_SECONDS || all.averageSpeed <= 0) return null
        return all.averageSpeed
    }

    /** [base] with its cruising speed moved toward what [days] show, kept within half and double of the level's. */
    fun apply(base: SkierProfile, days: List<SkiDayStats>): SkierProfile {
        val moving = observed(days) ?: return base
        val skied = SkiDayStats.combine(days).skiingTime
        val w = skied / (skied + HALF_WEIGHT_SECONDS)
        val mine = (moving * MOVING_TO_CRUISING).coerceIn(base.cruisingSpeed * 0.5, base.cruisingSpeed * 2.0)
        return base.copy(cruisingSpeed = base.cruisingSpeed * (1 - w) + mine * w)
    }
}
