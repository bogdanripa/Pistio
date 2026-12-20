package app.pistio.core.presence

/**
 * Has the ski day clearly begun? Fed GPS fixes (with altitude) at the ski area after arriving, it answers yes on
 * a lift ride (at least [climb] m up, steeper than a road) or a run (at least [descent] m down, steeper than a road,
 * at skiing speed). Driving up to the resort, walking around the base or sitting in a café never count; then
 * the app only asks ("Skiing at Sinaia? Start"). Pure logic, so it's tested on made-up and real tracks.
 */
class SkiStartDetector(
    val climb: Double = 120.0,
    val descent: Double = 80.0,
    /** Roads up mountains rarely go steeper than 12 %; lifts and pistes are well above. */
    val minGradient: Double = 0.18,
    val runSpeed: Double = 3.0,
    /** Only movements within this many seconds count. */
    val window: Double = 20 * 60.0,
) {
    /** For Swift, which can't use default arguments. */
    constructor() : this(120.0, 80.0, 0.18, 3.0, 20 * 60.0)

    enum class Sign { NONE, LIFT, RUN }

    private val fixes = ArrayDeque<PresenceSample>()

    fun reset() = fixes.clear()

    /** A new fix; returns what it shows (LIFT or RUN once the day has clearly begun). Fixes without altitude are ignored. */
    fun add(s: PresenceSample): Sign {
        val alt = s.altitude ?: return Sign.NONE
        while (fixes.isNotEmpty() && s.time - fixes.first().time > window) fixes.removeFirst()
        var sign = Sign.NONE
        for (p in fixes) {
            val pa = p.altitude ?: continue
            val dt = s.time - p.time
            if (dt <= 0) continue
            val flat = p.coordinate.distanceTo(s.coordinate).coerceAtLeast(1.0)
            val up = alt - pa
            if (up >= climb && up / flat >= minGradient) { sign = Sign.LIFT; break }
            val down = pa - alt
            val speed = kotlin.math.sqrt(flat * flat + down * down) / dt
            if (down >= descent && down / flat >= minGradient && speed >= runSpeed) { sign = Sign.RUN; break }
        }
        fixes.addLast(s)
        return sign
    }
}
