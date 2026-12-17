package app.pistio.core.activity

/**
 * Barometric altitude, anchored by GPS. The barometer is smooth and quick (it sees every 2 m you drop) but
 * drifts with the weather; GPS altitude is noisy but doesn't drift. So: barometer for the shape, a slowly
 * learned offset from good GPS fixes for the level. Until there's a barometer reading, GPS is all there is.
 */
class AltitudeFusion(
    /** How much one good GPS fix moves the offset (0..1). Small: the offset follows weather, not GPS noise. */
    private val gain: Double = 0.05,
    /** GPS fixes with a worse vertical accuracy than this (m) don't move the offset. */
    private val maxVerticalAccuracy: Double = 25.0,
) {
    private var offset: Double? = null
    private var baro: Double? = null
    private var gps: Double? = null

    /** Raw pressure altitude (standard atmosphere), in metres. */
    fun barometer(pressureAltitude: Double) { baro = pressureAltitude }

    /** A GPS altitude and its vertical accuracy (m), when the phone gives one. */
    fun gps(altitude: Double, verticalAccuracy: Double?) {
        gps = altitude
        val b = baro ?: return
        if (verticalAccuracy != null && verticalAccuracy > maxVerticalAccuracy) return
        val o = altitude - b
        offset = offset?.let { it + (o - it) * gain } ?: o
    }

    /** The best altitude now, or null with neither sensor. */
    val altitude: Double?
        get() {
            val b = baro; val o = offset
            return if (b != null && o != null) b + o else gps
        }

    companion object {
        /** Pressure (hPa) to altitude in the standard atmosphere, as Android's SensorManager.getAltitude does. */
        fun pressureAltitude(hPa: Double, seaLevelHPa: Double = 1013.25): Double =
            44330.0 * (1.0 - (hPa / seaLevelHPa).let { r -> kotlin.math.exp(kotlin.math.ln(r) / 5.255) })
    }
}
