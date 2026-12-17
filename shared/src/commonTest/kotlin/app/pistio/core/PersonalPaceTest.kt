package app.pistio.core

import app.pistio.core.activity.SkiDayStats
import app.pistio.core.routing.PersonalPace
import app.pistio.core.routing.SkierProfile
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PersonalPaceTest {
    private val base = SkierProfile.INTERMEDIATE

    private fun day(skiingMinutes: Double, speed: Double) =
        SkiDayStats(skiingTime = skiingMinutes * 60, downhillDistance = skiingMinutes * 60 * speed, averageSpeed = speed)

    @Test fun tooLittleSkiingKeepsTheLevelSpeed() {
        assertEquals(base, PersonalPace.apply(base, listOf(day(5.0, 15.0))))
        assertEquals(base, PersonalPace.apply(base, emptyList()))
    }

    @Test fun aFastSkierGetsShorterTimes() {
        val fast = PersonalPace.apply(base, listOf(day(120.0, 12.0)))
        assertTrue(fast.cruisingSpeed > base.cruisingSpeed + 1, "${fast.cruisingSpeed}")
    }

    @Test fun aSlowSkierGetsLongerTimes() {
        val slow = PersonalPace.apply(base, listOf(day(120.0, 4.0)))
        assertTrue(slow.cruisingSpeed < base.cruisingSpeed - 0.5, "${slow.cruisingSpeed}")
    }

    @Test fun moreDaysPullFurtherTowardYou() {
        val one = PersonalPace.apply(base, listOf(day(60.0, 12.0))).cruisingSpeed
        val five = PersonalPace.apply(base, List(5) { day(120.0, 12.0) }).cruisingSpeed
        assertTrue(five > one)
        assertTrue(five < 12.0 * PersonalPace.MOVING_TO_CRUISING + 0.01)
    }

    @Test fun neverBeyondDoubleOrHalfTheLevel() {
        val wild = PersonalPace.apply(base, List(30) { day(300.0, 40.0) }).cruisingSpeed
        assertTrue(wild <= base.cruisingSpeed * 2.0 + 1e-9)
        val crawl = PersonalPace.apply(base, List(30) { day(300.0, 0.5) }).cruisingSpeed
        assertTrue(crawl >= base.cruisingSpeed * 0.5 - 1e-9)
    }
}
