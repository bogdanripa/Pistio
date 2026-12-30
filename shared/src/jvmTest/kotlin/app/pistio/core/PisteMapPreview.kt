package app.pistio.core

import app.pistio.core.map.LayerKind
import app.pistio.core.map.LayerLine
import app.pistio.core.map.LiftKind
import app.pistio.core.map.MapLabel
import app.pistio.core.map.MapSymbol
import app.pistio.core.map.OsmImporter
import app.pistio.core.map.PisteDifficulty
import app.pistio.core.map.PisteLayers
import app.pistio.core.map.PisteMapStyle
import app.pistio.core.map.ResortMap
import app.pistio.core.map.ToiletLevel
import app.pistio.core.map.WayType
import java.awt.BasicStroke
import java.awt.Color
import java.awt.Font
import java.awt.Graphics2D
import java.awt.RenderingHints
import java.awt.geom.Ellipse2D
import java.awt.geom.Path2D
import java.awt.geom.RoundRectangle2D
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO
import kotlin.math.floor
import kotlin.test.Test

/**
 * Renders the piste-map style to PNG, to look at it without a phone. Does nothing unless
 * PISTIO_PREVIEW (output folder) and PISTIO_OSM_JSON are set; PISTIO_TILES may hold z/x/y.png base tiles.
 * PISTIO_VIEW "south,west,north,east,zoom" draws one place, PISTIO_SCALE pixels a point; PISTIO_OPEN names the only
 * slopes and lifts that are open ("18,Telegondola"), all others are closed today.
 * Draws exactly what the apps draw: same [PisteMapStyle] labels, colours, widths and decluttering.
 */
class PisteMapPreview {
    data class View(val name: String, val south: Double, val west: Double, val north: Double, val east: Double, val zoom: Double)

    @Test
    fun render() {
        val outDir = System.getenv("PISTIO_PREVIEW") ?: return
        val map = OsmImporter.build(System.getenv("PISTIO_RESORT_ID") ?: "real", "Preview", File(System.getenv("PISTIO_OSM_JSON")!!).readText())
        val tiles = System.getenv("PISTIO_TILES")?.let(::File)
        val open = System.getenv("PISTIO_OPEN")?.split(",")?.map { it.trim() }
        val closed = if (open == null) emptySet() else map.ways.values.filter { w -> open.none { it == w.ref || (it.length > 3 && w.name?.contains(it, true) == true) } }.map { it.id }.toSet()
        val labels = PisteMapStyle.markClosed(PisteMapStyle.labels(map), closed)
        val one = System.getenv("PISTIO_VIEW")?.split(",")?.map { it.toDouble() }
        val scale = System.getenv("PISTIO_SCALE")?.toDouble() ?: 1.0
        for (v in one?.let { (s, w, n, e, z) -> listOf(View("view-z$z", s, w, n, e, z)) } ?: listOf(
            View("campiglio-z14", 46.200, 10.790, 46.258, 10.915, 14.0),
            View("spinale-groste-z15", 46.215, 10.820, 46.240, 10.880, 15.0),
        )) {
            File(outDir).mkdirs()
            ImageIO.write(draw(map, labels, v, tiles, closed, scale), "png", File(outDir, "${v.name}.png"))
            println("preview ${v.name} written")
        }
    }

    private fun Long.awt() = Color(this.toInt(), true)

    private fun draw(map: ResortMap, all: List<MapLabel>, v: View, tiles: File?, closed: Set<String>, scale: Double): BufferedImage {
        val z = v.zoom
        val (x0, y0) = PisteMapStyle.pixel(Coordinate(v.north, v.west), z)
        val (x1, y1) = PisteMapStyle.pixel(Coordinate(v.south, v.east), z)
        val img = BufferedImage(((x1 - x0) * scale).toInt(), ((y1 - y0) * scale).toInt(), BufferedImage.TYPE_INT_ARGB)
        val g = img.createGraphics()
        g.scale(scale, scale)
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
        g.color = PisteMapStyle.SNOW.awt()
        g.fillRect(0, 0, img.width, img.height)
        fun xy(c: Coordinate): Pair<Double, Double> = PisteMapStyle.pixel(c, z).let { (x, y) -> x - x0 to y - y0 }

        // Base relief, washed out towards snow white like a printed map.
        if (tiles != null) {
            for (tx in floor(x0 / 256).toInt()..floor(x1 / 256).toInt()) for (ty in floor(y0 / 256).toInt()..floor(y1 / 256).toInt()) {
                val f = File(tiles, "${v.zoom.toInt()}/$tx/$ty.png")
                if (f.exists()) g.drawImage(filtered(ImageIO.read(f)), (tx * 256 - x0).toInt(), (ty * 256 - y0).toInt(), null)
            }
        }

        fun path(points: List<Coordinate>) = Path2D.Double().apply {
            points.forEachIndexed { i, c -> val (x, y) = xy(c); if (i == 0) moveTo(x, y) else lineTo(x, y) }
        }
        val pw = PisteMapStyle.pisteWidth(z).toFloat()
        val lw = PisteMapStyle.liftWidth(z).toFloat()
        val cw = PisteMapStyle.casingWidth(z).toFloat()
        val round = { w: Float -> BasicStroke(w, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND) }
        val pistes = map.ways.values.filter { it.type == WayType.PISTE }.sortedBy { PisteMapStyle.drawOrder(it.difficulty) }
            .filter { it.id !in closed }
        val lifts = map.ways.values.filter { it.isLift && it.id !in closed }
        // Closed today, from the same pre-built lines as the apps.
        val shut = PisteLayers.build(map, closed).let { l -> l.pistes.filter { it.closed } + l.lifts.filter { it.closed } }
        fun width(l: LayerLine) = if (l.kind == LayerKind.LIFT) PisteMapStyle.closedLiftWidth(z) else PisteMapStyle.closedWidth(z)
        for (l in shut) {
            g.color = PisteMapStyle.CLOSED_EDGE.awt(); g.stroke = round((width(l) + 2 * PisteMapStyle.CLOSED_EDGE_WIDTH).toFloat())
            g.draw(path(l.coordinates(PisteLayers.level(z))))
        }
        for (l in shut) {
            g.color = PisteMapStyle.closedColor(l.color).awt()
            g.stroke = BasicStroke(width(l).toFloat(), BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND, 1f,
                PisteMapStyle.closedDots(width(l)).map { it.toFloat() }.toFloatArray(), 0f)
            g.draw(path(l.coordinates(PisteLayers.level(z))))
        }
        g.color = PisteMapStyle.CASING.awt(); g.stroke = round(pw + 2 * cw)
        pistes.forEach { g.draw(path(it.geometry)) }
        pistes.forEach { g.color = PisteMapStyle.pisteColor(it.difficulty).awt(); g.stroke = round(pw); g.draw(path(it.geometry)) }
        g.color = PisteMapStyle.CASING.awt(); g.stroke = round(lw + 2 * cw)
        lifts.forEach { g.draw(path(it.geometry)) }
        g.color = PisteMapStyle.LIFT.awt(); g.stroke = BasicStroke(lw)
        lifts.forEach { g.draw(path(it.geometry)) }

        for (l in PisteMapStyle.visible(all, z)) {
            val (x, y) = xy(l.at)
            if (x < -40 || y < -40 || x > img.width + 40 || y > img.height + 40) continue
            when (l.symbol) {
                MapSymbol.STATION -> {
                    g.color = Color.WHITE; g.fillRect((x - 5).toInt(), (y - 5).toInt(), 10, 10)
                    g.color = PisteMapStyle.LIFT.awt(); g.fillRect((x - 3.5).toInt(), (y - 3.5).toInt(), 7, 7)
                }
                MapSymbol.PISTE_NUMBER -> {
                    val r = 10.0
                    g.color = Color.WHITE; g.fillOval((x - r - 1.5).toInt(), (y - r - 1.5).toInt(), (2 * r + 3).toInt(), (2 * r + 3).toInt())
                    val color = PisteMapStyle.pisteColor(l.difficulty)
                    g.color = (if (l.closed) PisteMapStyle.closedColor(color) else color).awt(); g.fill(Ellipse2D.Double(x - r, y - r, 2 * r, 2 * r))
                    if (l.closed) { g.color = Color.WHITE; g.fill(Ellipse2D.Double(x - 8.75, y - 8.75, 17.5, 17.5)) }
                    g.font = Font(Font.SANS_SERIF, Font.BOLD, if (l.text.length > 2) 10 else 12)
                    centred(g, l.text, x, y, if (l.closed) color.awt() else Color.WHITE, null)
                }
                MapSymbol.PISTE_NAME -> {
                    g.font = Font(Font.SANS_SERIF, Font.BOLD or Font.ITALIC, 11)
                    centred(g, l.text, x, y, PisteMapStyle.pisteColor(l.difficulty).awt(), Color.WHITE)
                }
                MapSymbol.LIFT -> {
                    val t = g.transform
                    g.translate(x, y); g.rotate(Math.toRadians(l.angle)); g.translate(0.0, -8.0)
                    g.font = Font(Font.SANS_SERIF, Font.BOLD, 11)
                    // The lift's icon ahead of its name, upright: 15 pt tile, 3 pt gap.
                    val tw = g.fontMetrics.stringWidth(l.text)
                    val left = -(15.0 + 3.0) / 2 - tw / 2.0
                    val bt = g.transform
                    g.translate(left + 7.5, 0.0); g.rotate(-Math.toRadians(l.angle))
                    g.color = Color.WHITE; g.fill(RoundRectangle2D.Double(-9.0, -9.0, 18.0, 18.0, 9.0, 9.0))
                    g.color = PisteMapStyle.LIFT.awt(); g.fill(RoundRectangle2D.Double(-7.5, -7.5, 15.0, 15.0, 7.0, 7.0))
                    g.translate(-5.85, -5.85); g.scale(11.7 / 24, 11.7 / 24)
                    g.color = Color.WHITE; g.fill(liftIconPath(LiftKind.of(l.liftType).iconPath))
                    g.transform = bt
                    centred(g, l.text, left + 18.0 + tw / 2.0, 0.0, PisteMapStyle.LIFT.awt(), Color.WHITE)
                    g.transform = t
                }
                MapSymbol.TOWN -> {
                    g.font = Font(Font.SANS_SERIF, Font.BOLD, PisteMapStyle.TOWN_SIZE.toInt())
                    centred(g, l.text, x, y, PisteMapStyle.AREA_TEXT.awt(), Color(255, 255, 255, 230))
                }
                MapSymbol.AREA -> {
                    g.font = Font(Font.SERIF, Font.BOLD, 19)
                    centred(g, l.text, x, y + PisteMapStyle.offsetY(l.symbol), PisteMapStyle.AREA_TEXT.awt(), Color(255, 255, 255, 230))
                }
                MapSymbol.RESTAURANT, MapSymbol.BAR -> {
                    icon(g, x, y, if (l.symbol == MapSymbol.BAR) PisteMapStyle.BAR.awt() else PisteMapStyle.HUT.awt(), if (l.symbol == MapSymbol.BAR) "B" else "")
                    if (l.symbol == MapSymbol.RESTAURANT) hut(g, x, y)
                    if (l.toilets != null) wc(g, x + 13, y - 11, l.toilets, small = true)
                }
                MapSymbol.RENTAL -> {
                    icon(g, x, y, PisteMapStyle.RENTAL.awt(), "")
                    val t = g.transform
                    g.translate(x - 7, y - 7); g.scale(14.0 / 24, 14.0 / 24)
                    g.color = Color.WHITE; g.fill(liftIconPath(app.pistio.core.map.LiftIcons.SKIS)); g.transform = t
                }
                MapSymbol.TOILETS -> wc(g, x, y, l.toilets ?: ToiletLevel.UNKNOWN, small = false)
            }
        }
        g.font = Font(Font.SANS_SERIF, Font.PLAIN, 10)
        g.color = Color(0, 0, 0, 160)
        g.drawString("Map data © OpenStreetMap contributors (ODbL) · relief © OpenTopoMap (CC-BY-SA)", 6, img.height - 6)
        g.dispose()
        return img
    }

    /** The same colour matrix the Android map applies to its base tiles. */
    private fun filtered(src: BufferedImage): BufferedImage {
        val m = PisteMapStyle.baseColorMatrix()
        val out = BufferedImage(src.width, src.height, BufferedImage.TYPE_INT_ARGB)
        for (y in 0 until src.height) for (x in 0 until src.width) {
            val c = Color(src.getRGB(x, y))
            val v = (0..2).map { i -> (m[i * 5] * c.red + m[i * 5 + 1] * c.green + m[i * 5 + 2] * c.blue + m[i * 5 + 4]).toInt().coerceIn(0, 255) }
            out.setRGB(x, y, Color(v[0], v[1], v[2]).rgb)
        }
        return out
    }

    private fun centred(g: Graphics2D, text: String, x: Double, y: Double, fill: Color, halo: Color?) {
        val fm = g.fontMetrics
        val tx = (x - fm.stringWidth(text) / 2.0).toFloat()
        val ty = (y + fm.ascent / 2.0 - 1).toFloat()
        if (halo != null) {
            val outline = g.font.createGlyphVector(g.fontRenderContext, text).getOutline(tx, ty)
            g.color = halo; g.stroke = BasicStroke(3f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND); g.draw(outline)
        }
        g.color = fill
        g.drawString(text, tx, ty)
    }

    private fun icon(g: Graphics2D, x: Double, y: Double, fill: Color, letter: String) {
        val box = RoundRectangle2D.Double(x - 10, y - 10, 20.0, 20.0, 7.0, 7.0)
        g.color = Color.WHITE; g.stroke = BasicStroke(3f); g.draw(box)
        g.color = fill; g.fill(box)
        if (letter.isNotEmpty()) { g.font = Font(Font.SANS_SERIF, Font.BOLD, 12); centred(g, letter, x, y, Color.WHITE, null) }
    }

    /** A little hut: roof and walls, as printed maps draw mountain restaurants. */
    private fun hut(g: Graphics2D, x: Double, y: Double) {
        g.color = Color.WHITE
        g.fill(Path2D.Double().apply { moveTo(x - 6, y - 0.5); lineTo(x, y - 6.5); lineTo(x + 6, y - 0.5); closePath() })
        g.fillRect((x - 4).toInt(), (y - 1).toInt(), 8, 7)
    }

    private fun wc(g: Graphics2D, x: Double, y: Double, level: ToiletLevel, small: Boolean) {
        val w = if (small) 18.0 else 22.0
        val h = if (small) 12.0 else 15.0
        val box = RoundRectangle2D.Double(x - w / 2, y - h / 2, w, h, 5.0, 5.0)
        val fill = if (level == ToiletLevel.SLOPE_LEVEL) PisteMapStyle.WC_SLOPE_LEVEL.awt() else PisteMapStyle.WC.awt()
        g.color = Color.WHITE; g.stroke = BasicStroke(2f); g.draw(box)
        g.color = fill; g.fill(box)
        g.font = Font(Font.SANS_SERIF, Font.BOLD, if (small) 8 else 10)
        centred(g, "WC", x, y, Color.WHITE, null)
    }
}
