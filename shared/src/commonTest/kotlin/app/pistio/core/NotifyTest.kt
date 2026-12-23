package app.pistio.core

import app.pistio.core.i18n.Lang
import app.pistio.core.notify.AlsoSkiing
import app.pistio.core.notify.ArrivalAnswer
import app.pistio.core.notify.NotifyPrefs
import app.pistio.core.notify.NotifyType
import app.pistio.core.notify.SnowNotice
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NotifyTest {
    @Test fun prefsMatchTheServerKeys() {
        val p = Json.decodeFromString(NotifyPrefs.serializer(), """{"requests":true,"friendDays":false,"messages":true,"groups":true,"arrival":true,"season":true,"snow":false,"updates":true}""")
        assertFalse(p.isOn(NotifyType.SNOW)); assertFalse(p.isOn(NotifyType.FRIEND_DAYS)); assertTrue(p.isOn(NotifyType.SEASON))
        assertTrue(p.with(NotifyType.SNOW, true).isOn(NotifyType.SNOW))
        assertEquals(listOf("requests", "friendDays", "messages", "groups", "arrival", "briefing", "season", "snow", "events", "eventsNew", "eventReminders", "eventMessages", "updates"), NotifyType.entries.map { it.key })
        assertEquals("Fresh snow", NotifyType.SNOW.title(Lang.EN)); assertEquals("Zăpadă proaspătă", NotifyType.SNOW.title(Lang.RO))
    }

    @Test fun alsoSkiingHere() {
        assertEquals("Bogdan is also skiing here", AlsoSkiing.title(listOf("Bogdan"), Lang.EN))
        assertEquals("Bogdan schiază în apropiere", AlsoSkiing.title(listOf("Bogdan"), Lang.RO))
        assertEquals("Bogdan and Filip are also skiing here", AlsoSkiing.title(listOf("Bogdan", "Filip"), Lang.EN))
        assertEquals("Bogdan, Filip and 2 more are also skiing here", AlsoSkiing.title(listOf("Bogdan", "Filip", "Ana", "Dan"), Lang.EN))
        assertNull(AlsoSkiing.title(emptyList(), Lang.EN))
        val a = Json { ignoreUnknownKeys = true }.decodeFromString(ArrivalAnswer.serializer(), """{"skiing":[{"id":"google:1","name":"Bogdan","since":1797760000}]}""")
        assertEquals("Bogdan", a.skiing.single().name)
    }

    @Test fun freshSnowOnlyNearby() {
        val push = mapOf("kind" to "snow", "silent" to "1", "cm" to "35", "lat" to "45.35", "lon" to "25.52", "radiusKm" to "250")
        val now = 1_000_000.0
        val bucharest = Coordinate(44.43, 26.10) // ~115 km
        val vienna = Coordinate(48.21, 16.37) // ~770 km
        assertTrue(SnowNotice.shouldShow(push, bucharest, now - 3600, now))
        assertFalse(SnowNotice.shouldShow(push, vienna, now - 3600, now))
        assertFalse(SnowNotice.shouldShow(push, bucharest, now - 4 * 86_400, now)) // where is the phone now? don't guess
        assertFalse(SnowNotice.shouldShow(push, null, null, now))
        assertFalse(SnowNotice.shouldShow(push, bucharest, now, now, enabled = false))
        assertFalse(SnowNotice.shouldShow(push - "lat", bucharest, now, now))
    }
}
