package app.pistio.core.map

import app.pistio.core.BoundingBox
import app.pistio.core.Coordinate
import kotlinx.serialization.Serializable
import kotlin.math.roundToInt

/**
 * A ski area the apps can download. Boxes are generous: the importer keeps only pistes and lifts.
 * [twoWayLifts] are OSM way ids of lifts that carry skiers in both directions (village links); OSM
 * has no reliable tag for that, and some are drawn top-to-bottom.
 */
@Serializable
data class ResortInfo(
    val id: String,
    val name: String,
    val box: BoundingBox,
    val twoWayLifts: List<Long> = emptyList(),
) {
    companion object {
        /**
         * Pilot resorts, first one first. Verify each network against the official resort map before
         * relying on it.
         */
        val presets = listOf(
            // Skiarea Campiglio Dolomiti di Brenta: Campiglio (5 Laghi, Pradalago, Spinale, Grostè),
            // Folgarida-Marilleva and Pinzolo, linked by the three-section Pinzolo–Campiglio Express.
            ResortInfo(
                "madonna-di-campiglio", "Madonna di Campiglio", BoundingBox(46.150, 10.720, 46.330, 10.920),
                twoWayLifts = listOf(242496883, 223679396, 223679392),
            ),
            ResortInfo("poiana-brasov", "Poiana Brașov", BoundingBox(45.565, 25.520, 45.610, 25.580)),
        )

        fun preset(id: String): ResortInfo? = presets.firstOrNull { it.id == id }

        /** Whatever ski area surrounds a position (≈ 7 × 7 km). */
        fun around(c: Coordinate): ResortInfo {
            fun r(x: Double) = (x * 100).roundToInt()
            return ResortInfo("area-${r(c.latitude)}-${r(c.longitude)}", "Ski area near you", BoundingBox.around(c, 3500.0))
        }
    }
}
