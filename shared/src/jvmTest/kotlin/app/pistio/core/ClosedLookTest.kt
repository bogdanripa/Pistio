package app.pistio.core

import app.pistio.core.map.MapSymbol
import app.pistio.core.map.OsmImporter
import app.pistio.core.map.PisteMapStyle
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** What's closed today is quieter on the map than what's open, at every zoom, and still dotted. */
class ClosedLookTest {
    private val zooms = generateSequence(9.0) { it + 0.25 }.takeWhile { it <= 19 }.toList()

    @Test
    fun closedIsThinnerThanOpen() = zooms.forEach { z ->
        assertTrue(PisteMapStyle.closedWidth(z) < PisteMapStyle.pisteWidth(z), "zoom $z")
        assertTrue(PisteMapStyle.closedLiftWidth(z) < PisteMapStyle.closedWidth(z), "zoom $z")
    }

    @Test
    fun theDotsStayApart() = zooms.forEach { z ->
        for (w in listOf(PisteMapStyle.closedWidth(z), PisteMapStyle.closedLiftWidth(z)))
            assertTrue(PisteMapStyle.closedDots(w)[1] - w >= 2.0, "at least 2 points between dots at zoom $z")
    }

    @Test
    fun aClosedSlopeKeepsItsColour() {
        assertEquals(0xA6E11B22L, PisteMapStyle.closedColor(0xFFE11B22L))
    }

    @Test
    fun onlyTheClosedOnesNumbersStepBack() {
        val map = OsmImporter.build("sinaia", "Sinaia", javaClass.getResource("/sinaia-osm.json")!!.readText())
        val labels = PisteMapStyle.labels(map)
        val shut = map.ways.values.filter { it.ref == "17" || it.isLift }.map { it.id }.toSet()
        val marked = PisteMapStyle.markClosed(labels, shut)
        assertEquals(setOf("17"), marked.filter { it.closed && it.symbol == MapSymbol.PISTE_NUMBER }.map { it.text }.toSet())
        assertTrue(marked.filter { it.symbol == MapSymbol.LIFT }.all { it.closed })
        assertTrue(marked.none { it.closed && it.symbol == MapSymbol.STATION })
        assertEquals(labels, marked.map { it.copy(closed = false) })
        assertEquals(labels, PisteMapStyle.markClosed(labels, emptySet()))
    }
}
