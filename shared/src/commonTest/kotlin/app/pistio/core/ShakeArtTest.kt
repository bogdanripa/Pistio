package app.pistio.core

import app.pistio.core.social.ArtPiece
import app.pistio.core.social.ArtStep
import app.pistio.core.social.ShakeArt
import app.pistio.core.social.ShakeMoment
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ShakeArtTest {
    private val frames = (0 until 990).map { it / 30.0 }

    /** Left and right edge of what a piece draws. */
    private fun ArtPiece.across(): Pair<Double, Double> {
        val xs = layer.shapes.first().steps.filter { it.kind != ArtStep.CLOSE }.map { a * it.x + c * it.y + tx }
        return xs.min() to xs.max()
    }

    /** The two phones: the only layer that is in every picture exactly twice, once mirrored, before the hands. */
    private fun phones(moment: ShakeMoment, t: Double): Pair<ArtPiece, ArtPiece> {
        val twice = ShakeArt.pieces(moment, t).filter { it.alpha == 1.0 && it.layer.shapes.size == 4 && it.layer.clip == null }
            .groupBy { it.layer.id }.values.first { it.size == 2 }
        return twice[0] to twice[1]
    }

    @Test
    fun thePhonesNeverComeCloseToEachOther() {
        for (moment in listOf(ShakeMoment.SHOW, ShakeMoment.LOOKING)) for (t in frames) {
            val (left, right) = phones(moment, t)
            val gap = right.across().first - left.across().second
            assertTrue(gap > ShakeArt.WIDTH / 6, "$moment at $t s: $gap")
            assertTrue(left.across().first > 0 && right.across().second < ShakeArt.WIDTH, "$moment at $t s: off the picture")
        }
    }

    @Test
    fun theyShakeOutOfSync() {
        // In sync, mirrored or side by side, one phone's tilt would always follow from the other's.
        val tilts = frames.filter { it in 1.0..4.0 }.map { phones(ShakeMoment.LOOKING, it).let { (l, r) -> l.b to r.b } }
        assertTrue(tilts.any { (l, r) -> l > .1 && r > .1 } && tilts.any { (l, r) -> l > .1 && r < -.1 })
    }

    @Test
    fun aFriendShowsOnlyWhenItSaysSo() {
        val looking = ShakeArt.pieces(ShakeMoment.LOOKING, 2.5).map { it.layer.id }.toSet()
        val friends = ShakeArt.pieces(ShakeMoment.FRIENDS, 2.5).map { it.layer.id }.toSet()
        val shown = ShakeArt.pieces(ShakeMoment.SHOW, 2.5).map { it.layer.id }.toSet()
        val friendOnly = friends - looking
        assertTrue(friendOnly.isNotEmpty() && shown.containsAll(friendOnly))
        for (t in frames) assertTrue(ShakeArt.pieces(ShakeMoment.LOOKING, t).none { it.layer.id in friendOnly })
        // With less motion too.
        assertTrue(ShakeArt.pieces(ShakeMoment.FRIENDS, 0.0, still = true).map { it.layer.id }.containsAll(friendOnly))
    }

    @Test
    fun aForgottenScreenStopsDrawing() {
        assertTrue(ShakeArt.moves(ShakeMoment.SHOW, 5.0))
        assertFalse(ShakeArt.moves(ShakeMoment.SHOW, 60.0))
        assertFalse(ShakeArt.moves(ShakeMoment.FRIENDS, 60.0))
        assertFalse(ShakeArt.moves(ShakeMoment.REST, 0.0))
    }

    @Test
    fun aRoundEndsWhereItBegan() {
        fun at(t: Double) = phones(ShakeMoment.SHOW, t).first
        assertEquals(at(0.0).tx, at(ShakeArt.ROUND - .001).tx, .5)
        assertTrue(abs(at(.9).tx - at(0.0).tx) + abs(at(.9).b - at(0.0).b) > .01)
    }
}
