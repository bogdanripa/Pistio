package app.pistio.core.events

import app.pistio.core.Coordinate
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Which country a point is in, offline, from rough outlines (`shared/catalog/countries.tsv`, written by tools/countries).
 * Nothing is decoded until it's needed, and then only the outlines near the point.
 */
class Countries private constructor(private val outlines: List<Outline>) {
    private class Outline(val country: String, val south: Double, val west: Double, val north: Double, val east: Double, val line: String)

    /** Every country [c] may be in: the one it's in, and those less than [accuracyM] (and what the outlines may be off by) away. */
    fun around(c: Coordinate, accuracyM: Double): List<String> {
        val reach = accuracyM + BORDER_M
        val dLat = reach / M_PER_DEGREE
        val kx = max(0.01, cos(c.latitude * PI / 180)) * M_PER_DEGREE
        val dLon = reach / kx
        val inside = HashMap<String, Boolean>()
        val near = LinkedHashSet<String>()
        for (o in outlines) {
            if (c.latitude < o.south - dLat || c.latitude > o.north + dLat || c.longitude < o.west - dLon || c.longitude > o.east + dLon) continue
            var odd = false
            var closest = Double.MAX_VALUE
            forEachSide(o.line) { aLat, aLon, bLat, bLon ->
                if ((aLat > c.latitude) != (bLat > c.latitude) && c.longitude < (bLon - aLon) * (c.latitude - aLat) / (bLat - aLat) + aLon) odd = !odd
                val ax = (aLon - c.longitude) * kx; val ay = (aLat - c.latitude) * M_PER_DEGREE
                val dx = (bLon - aLon) * kx; val dy = (bLat - aLat) * M_PER_DEGREE
                val l = dx * dx + dy * dy
                val t = if (l == 0.0) 0.0 else min(1.0, max(0.0, -(ax * dx + ay * dy) / l))
                val x = ax + t * dx; val y = ay + t * dy
                closest = min(closest, x * x + y * y)
            }
            if (odd) inside[o.country] = !(inside[o.country] ?: false)
            if (sqrt(closest) < reach) near += o.country
        }
        return (inside.filterValues { it }.keys + near).sorted()
    }

    companion object {
        /** How far the outlines may be from the real border, generously: closer than this to one, both countries are possible. */
        const val BORDER_M = 4_000.0
        private const val M_PER_DEGREE = 111_195.0

        /** ISO 3166-1 alpha-2, plus XK (Kosovo): the same list as server/eventrules.js. */
        val CODES: List<String> = ("AD AE AF AG AI AL AM AO AQ AR AS AT AU AW AX AZ BA BB BD BE BF BG BH BI BJ BL BM BN BO BQ BR BS BT BV BW BY BZ " +
            "CA CC CD CF CG CH CI CK CL CM CN CO CR CU CV CW CX CY CZ DE DJ DK DM DO DZ EC EE EG EH ER ES ET FI FJ FK FM FO FR GA GB GD GE GF GG GH " +
            "GI GL GM GN GP GQ GR GS GT GU GW GY HK HM HN HR HT HU ID IE IL IM IN IO IQ IR IS IT JE JM JO JP KE KG KH KI KM KN KP KR KW KY KZ LA LB " +
            "LC LI LK LR LS LT LU LV LY MA MC MD ME MF MG MH MK ML MM MN MO MP MQ MR MS MT MU MV MW MX MY MZ NA NC NE NF NG NI NL NO NP NR NU NZ OM " +
            "PA PE PF PG PH PK PL PM PN PR PS PT PW PY QA RE RO RS RU RW SA SB SC SD SE SG SH SI SJ SK SL SM SN SO SR SS ST SV SX SY SZ TC TD TF TG " +
            "TH TJ TK TL TM TN TO TR TT TV TW TZ UA UG UM US UY UZ VA VC VE VG VI VN VU WF WS XK YE YT ZA ZM ZW").split(' ')

        /** One country per line: its code, then an outline per tab: "south,west,north,east line" (box in 1/1000 degree). */
        fun parse(tsv: String): Countries = Countries(tsv.lineSequence().flatMap { row ->
            val fields = row.split('\t')
            fields.asSequence().drop(1).mapNotNull { f ->
                val space = f.indexOf(' ')
                val box = f.take(max(0, space)).split(',').mapNotNull { it.toIntOrNull() }
                if (box.size != 4) null else Outline(fields[0], box[0] / 1e3, box[1] / 1e3, box[2] / 1e3, box[3] / 1e3, f.substring(space + 1))
            }
        }.toList())

        /** Google's polyline format, 4 decimals; the first point is also the last. */
        private inline fun forEachSide(line: String, side: (Double, Double, Double, Double) -> Unit) {
            var i = 0; var lat = 0; var lon = 0
            var pLat = 0.0; var pLon = 0.0; var first = true
            while (i < line.length) {
                for (axis in 0..1) {
                    var v = 0; var shift = 0; var b: Int
                    do { b = line[i++].code - 63; v = v or ((b and 0x1f) shl shift); shift += 5 } while (b >= 0x20)
                    val d = if (v and 1 != 0) (v shr 1).inv() else v shr 1
                    if (axis == 0) lat += d else lon += d
                }
                val la = lat / 1e4; val lo = lon / 1e4
                if (!first) side(pLat, pLon, la, lo)
                pLat = la; pLon = lo; first = false
            }
        }
    }
}
