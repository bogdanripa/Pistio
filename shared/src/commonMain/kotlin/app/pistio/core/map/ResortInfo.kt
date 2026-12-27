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
    /** What people call areas, lifts and slopes here. */
    val names: List<SeedName> = emptyList(),
) {
    companion object {
        /** Seeded by the pilot group. Areas lead to the top of their main lift. */
        private val campiglioNames = listOf(
            SeedName("Marilleva", listOf("marileva", "marilleva 1400", "marileva 1400"), "12", WayType.LIFT),
            SeedName("Folgarida", emptyList(), "1", WayType.LIFT),
            SeedName("Spinale", listOf("monte spinale", "spinal"), "37", WayType.LIFT),
            SeedName("Grostè", listOf("groste", "grosté", "passo groste", "passo grostè", "grosta"), "46", WayType.LIFT),
            SeedName("5 Laghi", listOf("5 lague", "5 lagi", "cinque laghi", "5 lakes", "five lakes", "cinci lacuri", "5 lacuri"), "55", WayType.LIFT),
            SeedName("Pradalago", listOf("prada lago", "pradalgo"), "31", WayType.LIFT),
            // Lift 32 and slope 32 (Mastellissima, Marilleva) share a number; the group means the lift.
            SeedName("Fortini", listOf("32", "the 32", "fortini express", "fortini gondola"), "32", WayType.LIFT, toTop = false, isArea = false),
            SeedName("53", listOf("red 53", "53 red", "the 53", "53 rossa", "pradalago diretta", "roșie 53", "rosie 53"), "53", WayType.PISTE, toTop = false, isArea = false),
        )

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
                names = campiglioNames,
            ),
            ResortInfo("poiana-brasov", "Poiana Brașov", BoundingBox(45.565, 25.520, 45.610, 25.580)),
        )

        /** The presets' own entries in the bundled catalog: the same ski areas under another id. */
        val presetsInCatalog = mapOf("madonna-di-campiglio" to "ska-fd830ae87b", "poiana-brasov" to "ska-e057dafbfd")

        fun preset(id: String): ResortInfo? = presets.firstOrNull { it.id == id }

        /** Whatever ski area surrounds a position (≈ 7 × 7 km). */
        fun around(c: Coordinate): ResortInfo {
            fun r(x: Double) = (x * 100).roundToInt()
            return ResortInfo("area-${r(c.latitude)}-${r(c.longitude)}", "Ski area near you", BoundingBox.around(c, 3500.0))
        }
    }
}
