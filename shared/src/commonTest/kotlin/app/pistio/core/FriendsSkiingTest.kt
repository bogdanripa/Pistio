package app.pistio.core

import app.pistio.core.i18n.Lang
import app.pistio.core.i18n.Speech
import app.pistio.core.social.FriendsSkiing
import app.pistio.core.social.FriendsSkiing.Seen
import kotlinx.datetime.Instant
import kotlinx.datetime.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class FriendsSkiingTest {
    private val zone = TimeZone.of("Europe/Bucharest")
    private val en = Speech(Lang.EN, null)
    private val ro = Speech(Lang.RO, null)

    /** Saturday 2026-12-19, 09:30 in Bucharest. */
    private val now = Instant.parse("2026-12-19T07:30:00Z").toEpochMilliseconds() / 1000.0

    private fun seen(id: String, agoS: Double, skiing: Boolean? = true, paused: Boolean = false) =
        Seen(id, id.replaceFirstChar { it.uppercase() }, skiing, paused, now - agoS)

    private fun who(list: List<Seen>, loadedAgoS: Double? = 10.0, recording: Boolean = false, demo: Boolean = false) =
        FriendsSkiing.who(list, loadedAgoS?.let { now - it }, now, recording, demo, zone).map { it.id }

    @Test
    fun onlyFriendsRecordingNowMostRecentFirst() {
        val list = listOf(
            seen("daniel", 300.0),
            seen("sergiu", 20.0),
            seen("ana", 60.0, skiing = false),        // finished, still on the map a while
            seen("ioana", 30.0, paused = true),       // sharing paused
            seen("sergiu", 20.0),                     // twice in one answer: once
        )
        assertEquals(listOf("sergiu", "daniel"), who(list))
    }

    @Test
    fun nothingWhileRecordingForDemoOrWithoutAnAnswer() {
        val list = listOf(seen("sergiu", 20.0))
        assertTrue(who(list, recording = true).isEmpty())
        assertTrue(who(list, demo = true).isEmpty())
        assertTrue(who(list, loadedAgoS = null).isEmpty())
    }

    @Test
    fun offlineTheLastAnswerCountsForTwoHours() {
        val list = listOf(seen("sergiu", 90 * 60.0))
        assertEquals(listOf("sergiu"), who(list, loadedAgoS = 85 * 60.0))
        assertTrue(who(list, loadedAgoS = 2.5 * 3600).isEmpty())
        // The friend's own position over two hours old: not "already skiing" any more.
        assertTrue(who(listOf(seen("sergiu", 2.2 * 3600)), loadedAgoS = 60.0).isEmpty())
    }

    @Test
    fun yesterdayIsNotToday() {
        // 09:30 now; a fix at 23:50 last night is under 12 h old but not today.
        assertTrue(who(listOf(seen("night", 9 * 3600 + 40 * 60.0, skiing = true))).isEmpty())
        // Early morning (00:20): 40 minutes ago was yesterday.
        val justAfterMidnight = Instant.parse("2026-12-18T22:20:00Z").toEpochMilliseconds() / 1000.0
        val late = Seen("late", "Late", true, false, justAfterMidnight - 40 * 60)
        assertTrue(FriendsSkiing.who(listOf(late), justAfterMidnight, justAfterMidnight, false, false, zone).isEmpty())
    }

    @Test
    fun olderServerWithoutTheFlagGoesByFreshness() {
        assertEquals(listOf("fresh"), who(listOf(seen("fresh", 10 * 60.0, skiing = null), seen("old", 50 * 60.0, skiing = null))))
    }

    @Test
    fun theLineInEnglish() {
        assertEquals("", FriendsSkiing.line(emptyList(), en))
        assertEquals("Sergiu is already skiing. Let's go!", FriendsSkiing.line(listOf("Sergiu Popescu"), en))
        assertEquals("Sergiu and Daniel are already skiing. Let's go!", FriendsSkiing.line(listOf("Sergiu", "Daniel"), en))
        assertEquals("Sergiu, Daniel and 1 other are already skiing. Let's go!", FriendsSkiing.line(listOf("Sergiu", "Daniel", "Ana"), en))
        assertEquals("Sergiu, Daniel and 3 others are already skiing. Let's go!",
            FriendsSkiing.line(listOf("Sergiu", "Daniel", "Ana", "Ioana", "Mihai"), en))
    }

    @Test
    fun theLineInRomanianWithPlurals() {
        assertEquals("Sergiu e deja pe pârtie. Hai și tu!", FriendsSkiing.line(listOf("Sergiu"), ro))
        assertEquals("Sergiu și Daniel sunt deja pe pârtie. Hai și tu!", FriendsSkiing.line(listOf("Sergiu", "Daniel"), ro))
        assertEquals("Sergiu, Daniel și încă un prieten sunt deja pe pârtie. Hai și tu!", FriendsSkiing.line(listOf("Sergiu", "Daniel", "Ana"), ro))
        assertEquals("Sergiu, Daniel și încă 3 prieteni sunt deja pe pârtie. Hai și tu!",
            FriendsSkiing.line(listOf("Sergiu", "Daniel", "A", "B", "C"), ro))
        assertEquals("Sergiu, Daniel și încă 20 de prieteni sunt deja pe pârtie. Hai și tu!",
            FriendsSkiing.line(listOf("Sergiu", "Daniel") + (1..20).map { "F$it" }, ro))
    }

    @Test
    fun firstNames() {
        assertEquals("Ana", FriendsSkiing.firstName("Ana (demo)"))
        assertEquals("Sergiu", FriendsSkiing.firstName("Sergiu Popescu"))
        assertEquals("Madonna", FriendsSkiing.firstName("  Madonna  "))
    }
}
