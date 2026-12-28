package app.pistio.core

import app.pistio.core.i18n.Lang
import app.pistio.core.i18n.Speech
import app.pistio.core.social.FriendsTogether
import app.pistio.core.social.FriendsTogether.Someone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class FriendsTogetherTest {
    private val sp = Speech.of(Lang.EN)
    private val hut = Coordinate(45.5702, 25.5607)
    private fun east(m: Double) = Coordinate(hut.latitude, hut.longitude + m / (111_320 * 0.7))
    private fun ids(l: List<List<Someone>>) = l.map { b -> b.map { it.id } }

    @Test fun atOneHut_shareAMarker_newestInFront() {
        val all = listOf(Someone("a", "Andreea Pop", hut, true, 25), Someone("m", "Marc", east(4.0), true, 20), Someone("r", "Rafaela", east(9.0), true, 22))
        val b = FriendsTogether.of(all, 5.0, sp)
        assertEquals(listOf(listOf("m", "r", "a")), ids(b))
        assertEquals("Marc +2 · 20 min ago", FriendsTogether.label(b[0], sp))
    }

    @Test fun zoomedIn_theyComeApart() {
        val all = listOf(Someone("a", "Ana", hut), Someone("m", "Marc", east(60.0)))
        assertEquals(1, FriendsTogether.of(all, FriendsTogether.metresPerPoint(45.57, 13.0), sp).size)
        val near = FriendsTogether.of(all, FriendsTogether.metresPerPoint(45.57, 18.0), sp)
        assertEquals(listOf(listOf("a"), listOf("m")), ids(near))
        assertEquals("Ana", FriendsTogether.label(near[0], sp))
    }

    @Test fun someoneBeingShown_keepsTheirOwnMarker() {
        val all = listOf(Someone("a", "Ana", hut), Someone("m", "Marc", hut, alone = true), Someone("r", "Rafa", hut))
        val b = ids(FriendsTogether.of(all, 5.0, sp))
        assertTrue(listOf("m") in b && listOf("a", "r") in b)
    }

    @Test fun nobodyIsLost() {
        val all = (0 until 12).map { Someone("$it", "Name$it", east(it * 40.0), it % 3 == 0, it) }
        assertEquals(all.map { it.id }.toSet(), FriendsTogether.of(all, 3.0, sp).flatten().map { it.id }.toSet())
        assertEquals(12, FriendsTogether.of(all, 3.0, sp).sumOf { it.size })
    }
}
