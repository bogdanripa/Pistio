package app.pistio.core

import app.pistio.core.map.LiftIcons
import app.pistio.core.map.LiftKind
import app.pistio.core.map.LiftType
import app.pistio.core.map.OsmImporter
import app.pistio.core.map.liftKind
import java.awt.geom.Path2D
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Lift kinds on the real Campiglio map (resources/campiglio-osm.json, © OpenStreetMap contributors, ODbL), and the icons. */
class LiftKindTest {
    private val json = LiftKindTest::class.java.getResource("/campiglio-osm.json")!!.readText()
    private val map = OsmImporter.build("madonna-di-campiglio", "Campiglio", json)

    @Test
    fun campiglioLiftsHaveTheirKinds() {
        val lifts = map.ways.values.filter { it.isLift }
        val byKind = lifts.groupingBy { it.liftKind!! }.eachCount()
        println("Campiglio lift kinds: $byKind")
        // The extract: 29 chair_lift, 20 gondola, 5 platter + 2 drag_lift + 6 magic_carpet; no cable car.
        assertTrue(byKind.getValue(LiftKind.CHAIR) >= 25, "$byKind")
        assertTrue(byKind.getValue(LiftKind.GONDOLA) >= 15, "$byKind")
        assertTrue(byKind.getValue(LiftKind.DRAG) >= 8, "$byKind")
        assertNull(byKind[LiftKind.GENERIC], "every Campiglio lift has a known type: $byKind")
        // Every way keeps the kind its OSM type says.
        for (l in lifts) assertEquals(LiftKind.of(l.liftType), l.liftKind)
        // Slopes have none.
        assertTrue(map.ways.values.filter { !it.isLift }.all { it.liftKind == null })
        // The gondola to the top of Spinale is a gondola, the chairs are chairs.
        val spinale = lifts.first { it.name?.contains("Spinale", ignoreCase = true) == true && it.liftType == LiftType.GONDOLA }
        assertEquals(LiftKind.GONDOLA, spinale.liftKind)
    }

    @Test
    fun osmValuesMapToKinds() {
        assertEquals(LiftKind.GONDOLA, LiftKind.ofOsm("gondola"))
        assertEquals(LiftKind.GONDOLA, LiftKind.ofOsm("mixed_lift"))
        assertEquals(LiftKind.CHAIR, LiftKind.ofOsm("chair_lift"))
        assertEquals(LiftKind.CABLE_CAR, LiftKind.ofOsm("cable_car"))
        for (v in listOf("drag_lift", "t-bar", "j-bar", "platter", "rope_tow", "magic_carpet")) assertEquals(LiftKind.DRAG, LiftKind.ofOsm(v), v)
        assertEquals(LiftKind.GENERIC, LiftKind.of(LiftType.FUNICULAR))
        assertEquals(LiftKind.GENERIC, LiftKind.of(null))
        assertNull(LiftKind.ofOsm("station"))
        assertNull(LiftKind.ofOsm("goods"))
    }

    @Test
    fun iconsAreSolidWithOpenWindows() {
        for (k in LiftKind.entries) {
            val p = parse(LiftIcons.path(k))
            val b = p.bounds2D
            assertTrue(b.minX >= 0 && b.minY >= 0 && b.maxX <= 24 && b.maxY <= 24, "$k inside 24×24: $b")
            assertTrue(b.width > 15 && b.height > 15, "$k fills its box: $b")
        }
        // Nonzero: windows are holes, the rest of the cabin is solid, overlaps (hanger on cable) stay solid.
        val gondola = parse(LiftIcons.path(LiftKind.GONDOLA))
        assertFalse(gondola.contains(10.0, 14.0)); assertTrue(gondola.contains(12.0, 18.5)); assertTrue(gondola.contains(12.0, 5.0))
        val car = parse(LiftIcons.path(LiftKind.CABLE_CAR))
        assertFalse(car.contains(6.5, 14.5)); assertFalse(car.contains(17.5, 14.5)); assertTrue(car.contains(12.0, 19.0))
        assertTrue(car.contains(12.0, 3.0)) // carriage over the cables
        val chair = parse(LiftIcons.path(LiftKind.CHAIR))
        assertTrue(chair.contains(10.0, 18.0)); assertFalse(chair.contains(11.0, 15.0)) // seat; air between it and the armrest
        val drag = parse(LiftIcons.path(LiftKind.DRAG))
        assertTrue(drag.contains(7.0, 17.0)); assertFalse(drag.contains(7.0, 12.0))
    }

    /** With PISTIO_PREVIEW set: the five icons as the apps draw them, on light, on dark, and on the lift tile. */
    @Test
    fun iconSheet() {
        val out = System.getenv("PISTIO_PREVIEW") ?: return
        val px = 48.0
        val img = java.awt.image.BufferedImage((px * 1.5 * LiftKind.entries.size).toInt(), (px * 4.5).toInt(), java.awt.image.BufferedImage.TYPE_INT_ARGB)
        val g = img.createGraphics()
        g.setRenderingHint(java.awt.RenderingHints.KEY_ANTIALIASING, java.awt.RenderingHints.VALUE_ANTIALIAS_ON)
        g.color = java.awt.Color(0xF7F3EE); g.fillRect(0, 0, img.width, (px * 1.5).toInt())
        g.color = java.awt.Color(0x0B1530); g.fillRect(0, (px * 1.5).toInt(), img.width, (px * 1.5).toInt())
        g.color = java.awt.Color.WHITE; g.fillRect(0, (px * 3).toInt(), img.width, (px * 1.5).toInt())
        for ((i, k) in LiftKind.entries.withIndex()) {
            val x = px * 0.25 + i * px * 1.5
            for ((row, ink) in listOf(java.awt.Color(0x17171C), java.awt.Color.WHITE, java.awt.Color.WHITE).withIndex()) {
                val y = px * 0.25 + row * px * 1.5
                if (row == 2) { g.color = java.awt.Color(0x17171C); g.fill(java.awt.geom.RoundRectangle2D.Double(x - 4, y - 4, px + 8, px + 8, 14.0, 14.0)) }
                val t = g.transform
                g.translate(x, y); g.scale(px / 24, px / 24)
                g.color = ink; g.fill(liftIconPath(LiftIcons.path(k)))
                g.transform = t
            }
        }
        g.dispose()
        java.io.File(out).mkdirs()
        javax.imageio.ImageIO.write(img, "png", java.io.File(out, "lift-icons.png"))
    }

    private fun parse(d: String) = liftIconPath(d)
}

/** A shared lift icon as an AWT path, read the way the iOS app reads it (absolute M/L/H/V/Z), nonzero fill. */
internal fun liftIconPath(d: String): Path2D.Double {
    val p = Path2D.Double(Path2D.WIND_NON_ZERO)
    val tokens = Regex("[MLHVZ]|-?[0-9.]+").findAll(d).map { it.value }.toList()
    var i = 0; var x = 0.0; var y = 0.0
    fun num() = tokens[i++].toDouble()
    while (i < tokens.size) {
        when (tokens[i++]) {
            "M" -> { x = num(); y = num(); p.moveTo(x, y) }
            "L" -> { x = num(); y = num(); p.lineTo(x, y) }
            "H" -> { x = num(); p.lineTo(x, y) }
            "V" -> { y = num(); p.lineTo(x, y) }
            "Z" -> p.closePath()
            else -> error("unexpected token in $d")
        }
    }
    return p
}
