package app.pistio.core.map

import app.pistio.core.BoundingBox
import app.pistio.core.Coordinate
import kotlinx.serialization.Serializable
import kotlin.math.roundToInt

/** A ski area the apps can download. Boxes are generous: the importer keeps only pistes and lifts. */
@Serializable
data class ResortInfo(val id: String, val name: String, val box: BoundingBox) {
    companion object {
        /** Pilot candidates. Verify each network against the official resort map before relying on it. */
        val presets = listOf(
            ResortInfo("poiana-brasov", "Poiana Brașov", BoundingBox(45.565, 25.520, 45.610, 25.580)),
        )

        /** Whatever ski area surrounds a position (≈ 7 × 7 km). */
        fun around(c: Coordinate): ResortInfo {
            fun r(x: Double) = (x * 100).roundToInt()
            return ResortInfo("area-${r(c.latitude)}-${r(c.longitude)}", "Ski area near you", BoundingBox.around(c, 3500.0))
        }
    }
}
