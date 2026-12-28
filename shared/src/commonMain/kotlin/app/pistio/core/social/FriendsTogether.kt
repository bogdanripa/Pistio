package app.pistio.core.social

import app.pistio.core.Coordinate
import app.pistio.core.i18n.Speech
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.pow

/**
 * Friends standing in the same place on the map share one marker: their name tags lay on top of each other and none
 * could be read (Antonio, 28 Dec 2026: four people at one hut). Zoomed in far enough, they come apart again.
 */
object FriendsTogether {
    data class Someone(val id: String, val name: String, val at: Coordinate, val stale: Boolean = false, val minutesAgo: Int = 0,
                       /** Always their own marker: a friend being shown or followed, or one the group waits for. */
                       val alone: Boolean = false)

    /** Metres in one screen point at [zoom] (Web Mercator, 256-point tiles). */
    fun metresPerPoint(latitude: Double, zoom: Double): Double = 156_543.03392 * cos(latitude * PI / 180) / 2.0.pow(zoom)

    /**
     * Who shares a marker at this scale, whoever was seen last in front (theirs is the place and the name shown).
     * Everybody is in exactly one list.
     */
    fun of(all: List<Someone>, metresPerPoint: Double, sp: Speech): List<List<Someone>> {
        val out = mutableListOf<MutableList<Someone>>()
        for (s in all.sortedWith(compareBy({ it.stale }, { if (it.stale) it.minutesAgo else 0 }, { it.id }))) {
            val near = if (s.alone) null else out.firstOrNull { !it[0].alone && overlap(it[0], s, metresPerPoint, sp) }
            if (near != null) near += s else out += mutableListOf(s)
        }
        return out
    }

    /** "Marc", "Marc · 20 min ago", "Marc +2", "Marc +2 · 20 min ago". */
    fun label(together: List<Someone>, sp: Speech): String {
        val first = together.first()
        val name = firstName(first.name) + if (together.size > 1) " +${together.size - 1}" else ""
        return if (first.stale) "$name · ${FriendLive.ago(maxOf(1, first.minutesAgo) * 60.0, sp)}" else name
    }

    private fun firstName(name: String): String = name.removeSuffix(" (demo)").let { n -> n.split(" ").firstOrNull { it.isNotEmpty() } ?: n }

    /** One's name tag would lie on the other's tag, or one's face on the other's name. */
    private fun overlap(a: Someone, b: Someone, metresPerPoint: Double, sp: Speech): Boolean {
        val dy = abs(a.at.latitude - b.at.latitude) * 111_320 / metresPerPoint
        val dx = abs(a.at.longitude - b.at.longitude) * 111_320 * cos(a.at.latitude * PI / 180) / metresPerPoint
        val tags = (tagWidth(a, sp) + tagWidth(b, sp)) / 2
        return (dy < TAG_HEIGHT && dx < tags) || (dy < MARKER_HEIGHT && dx < FACE)
    }

    private fun tagWidth(s: Someone, sp: Speech): Double = label(listOf(s), sp).length * 6.0 + 14

    private const val TAG_HEIGHT = 18.0
    private const val MARKER_HEIGHT = 54.0
    private const val FACE = 30.0
}
