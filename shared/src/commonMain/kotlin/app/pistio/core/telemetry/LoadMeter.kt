package app.pistio.core.telemetry

import kotlin.math.roundToInt

/**
 * What the app takes of the phone, for the logs: memory now, and the processor since the sample before (100 % is one core busy all
 * the time). Sampled only when something is logged anyway (leaving and coming back to the screen, every 15 minutes of a ski day) or a
 * map has just opened, so it costs nothing. "too_high" names what is over the limits below: the daily look at the logs asks for it.
 * Bogdan, 29 Dec 2026, after iOS ended three recordings for their memory: "so we catch these things early on".
 */
class LoadMeter(private val iphone: Boolean) {
    private var cpu = 0.0
    private var at = 0.0

    /** [cpuSeconds]: the processor time since the app started; [clock]: any clock that goes on while the phone sleeps (s). */
    fun sample(memoryMB: Int, cpuSeconds: Double, clock: Double, onScreen: Boolean): Map<String, Any> {
        val span = if (at > 0) clock - at else 0.0
        val used = cpuSeconds - cpu
        cpu = cpuSeconds; at = clock
        val out = mutableMapOf<String, Any>("memory_mb" to memoryMB, "on_screen" to onScreen)
        val high = mutableListOf<String>()
        if (memoryMB > memoryLimit(onScreen)) high += "memory"
        // A second or two is all start-up and drawing: it says nothing about how the app runs.
        if (span >= SHORTEST && used >= 0) {
            val percent = 100 * used / span
            out["cpu_percent"] = (percent * 10).roundToInt() / 10.0
            out["cpu_span_s"] = span.toInt()
            if (span >= LONG_ENOUGH && percent > if (onScreen) CPU_ON_SCREEN else CPU_OFF_SCREEN) high += "cpu"
        }
        if (high.isNotEmpty()) out["too_high"] = high.joinToString(",")
        return out
    }

    /** iOS counts the app's own memory, Android also what it shares with others: its numbers are higher for the same app. */
    private fun memoryLimit(onScreen: Boolean) = when {
        iphone -> if (onScreen) 600 else 500
        else -> if (onScreen) 900 else 600
    }

    companion object {
        private const val SHORTEST = 5.0
        private const val LONG_ENOUGH = 60.0
        const val CPU_ON_SCREEN = 80.0
        const val CPU_OFF_SCREEN = 10.0
    }
}
