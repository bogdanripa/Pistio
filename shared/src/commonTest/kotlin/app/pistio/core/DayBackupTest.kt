package app.pistio.core

import app.pistio.core.activity.DaySummary
import app.pistio.core.activity.SkiDayStats
import app.pistio.core.activity.TrackSource
import app.pistio.core.backup.BackupDay
import app.pistio.core.backup.BackupListing
import app.pistio.core.backup.BackupMemory
import app.pistio.core.backup.DayBackup
import kotlinx.datetime.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DayBackupTest {
    private fun day(id: String, n: Int, hours: Double = 5.0): DaySummary {
        val start = 1_798_000_000.0 + n * 86400
        val end = start + hours * 3600
        return DaySummary(id, null, start, end, TrackSource.RECORDED, null, SkiDayStats(), null,
            "${(start / 60).toLong()}-${(end / 60).toLong()}-462353,108405")
    }

    /** server/backup.js, as far as the phones can tell. */
    private class Server {
        val days = mutableListOf<Pair<BackupDay, DaySummary>>()
        val deleted = mutableListOf<BackupDay>()
        fun listing() = BackupListing(days.map { it.first }, deleted.toList())
        fun put(d: DaySummary) {
            val b = BackupDay(d.id, DayBackup.rev(d))
            days.removeAll { it.first.id == d.id }
            days += b to d
            deleted.removeAll { it.id == b.id || it.rev == b.rev }
        }
        fun delete(b: BackupDay) {
            days.removeAll { it.first.id == b.id || it.first.rev == b.rev }
            deleted += b
        }
    }

    private class Phone(val server: Server, var user: String = "ana") {
        val days = mutableListOf<DaySummary>()
        var memory = BackupMemory()
        fun add(d: DaySummary) { days.removeAll { it.id == d.id }; days += d; memory = memory.claim(listOf(d.id), user) }
        fun delete(id: String) { val d = days.first { it.id == id }; days.remove(d); memory = memory.deleted(d, user) }
        /** Returns how many days moved. */
        fun sync(): Int {
            memory = memory.claim(days.map { it.id }, user)
            val p = DayBackup.plan(memory, user, days, server.listing())
            p.matched.forEach { memory = memory.synced(it.id, it.rev, user) }
            p.deletes.forEach { server.delete(BackupDay(it.id, it.rev)); memory = memory.deleteSent(it) }
            p.removals.forEach { id -> days.removeAll { it.id == id }; memory = memory.forgotten(id) }
            p.uploads.forEach { b -> server.put(days.first { it.id == b.id }); memory = memory.synced(b.id, b.rev, user) }
            p.downloads.forEach { b ->
                days.removeAll { it.id == b.id }
                days += server.days.first { it.first == b }.second
                memory = memory.synced(b.id, b.rev, user)
            }
            memory = BackupMemory.decode(memory.encode())
            return p.transfers + p.deletes.size + p.removals.size
        }
        val ids get() = days.map { it.id }.sorted()
    }

    @Test
    fun aNewPhoneGetsEverythingBack() {
        val s = Server()
        val old = Phone(s).apply { add(day("a", 1)); add(day("b", 2)) }
        assertEquals(2, old.sync())
        assertEquals(0, old.sync(), "nothing changed, nothing moves")
        val new = Phone(s)
        new.sync()
        assertEquals(listOf("a", "b"), new.ids)
        assertEquals(0, new.sync())
    }

    @Test
    fun twoPhonesEndUpWithTheSameDays() {
        val s = Server()
        val one = Phone(s).apply { add(day("a", 1)); sync() }
        val two = Phone(s).apply { add(day("b", 2)); sync() }
        one.sync()
        assertEquals(listOf("a", "b"), one.ids)
        assertEquals(one.ids, two.ids)
    }

    @Test
    fun theSameFileImportedOnTwoPhonesIsOneDay() {
        val s = Server()
        val one = Phone(s).apply { add(day("x1", 1)); sync() }
        val two = Phone(s).apply { add(day("x2", 1)) }
        assertEquals(0, two.sync())
        assertEquals(listOf("x2"), two.ids)
        // Deleted on one, it goes from the other too, whatever its id there.
        one.delete("x1"); one.sync(); two.sync()
        assertEquals(emptyList(), two.ids)
        assertEquals(emptyList(), s.days)
    }

    @Test
    fun aDeletedDayStaysDeletedEverywhere() {
        val s = Server()
        val one = Phone(s).apply { add(day("a", 1)); add(day("b", 2)); sync() }
        val two = Phone(s).apply { sync() }
        one.delete("a")
        one.sync()
        two.sync()
        assertEquals(listOf("b"), two.ids)
        assertEquals(listOf("b"), Phone(s).apply { sync() }.ids)
    }

    @Test
    fun importingADeletedDayAgainBringsItBack() {
        val s = Server()
        val one = Phone(s).apply { add(day("a", 1)); sync(); delete("a"); sync() }
        one.add(day("a2", 1))
        one.sync(); one.sync()
        assertEquals(listOf("a2"), one.ids)
        // Deleted and imported again before any sync.
        one.delete("a2"); one.add(day("a3", 1)); one.sync(); one.sync()
        assertEquals(listOf("a3"), one.ids)
        assertEquals(listOf("a3"), s.days.map { it.first.id })
    }

    @Test
    fun aDayThatWentOnAfterARestartReplacesTheShorterOne() {
        val s = Server()
        val one = Phone(s).apply { add(day("a", 1, 2.0)); sync() }
        val two = Phone(s).apply { sync() }
        one.add(day("a", 1, 6.0)); one.sync(); two.sync()
        assertEquals(6 * 3600.0, two.days.single().let { it.end - it.start })
        assertEquals(0, one.sync())
    }

    @Test
    fun aDayThatGrewSinceItWasDeletedElsewhereIsKept() {
        val s = Server()
        val one = Phone(s).apply { add(day("a", 1, 2.0)); sync() }
        val two = Phone(s).apply { sync() }
        two.delete("a"); two.sync()
        one.add(day("a", 1, 6.0)); one.sync()
        assertEquals(listOf("a"), one.ids)
        assertEquals(listOf("a"), Phone(s).apply { sync() }.ids)
    }

    @Test
    fun anotherAccountOnTheSamePhoneNeverGetsMyDays() {
        val ana = Server(); val dan = Server()
        val phone = Phone(ana).apply { add(day("a", 1)); sync() }
        val asDan = Phone(dan, "dan").apply { days += phone.days; memory = phone.memory }
        asDan.delete("a")
        asDan.add(day("d", 3))
        asDan.sync()
        assertEquals(listOf("d"), dan.days.map { it.first.id })
        assertEquals(emptyList(), dan.deleted)
        // Ana's deletion waits for Ana.
        assertEquals(listOf("ana"), asDan.memory.deletes.map { it.owner })
    }

    @Test
    fun mobileDataTakesTheNewestFewFirst() {
        val s = Server()
        Phone(s).apply { repeat(20) { add(day("s$it", it)) }; sync() }
        val phone = Phone(s).apply { repeat(4) { add(day("l$it", 100 + it)) } }
        val p = DayBackup.plan(phone.memory, "ana", phone.days, s.listing()).limited(6)
        assertEquals(listOf("l3", "l2", "l1", "l0"), p.uploads.map { it.id })
        assertEquals(listOf("s19", "s18"), p.downloads.map { it.id })
    }

    @Test
    fun oncePerDayInTheEvening() {
        val tz = TimeZone.of("Europe/Bucharest")
        val noon = 1_797_933_600.0 // 2026-12-22 12:00 in Bucharest
        fun due(lastAt: Double, now: Double, partial: Boolean = false, metered: Boolean = false, recording: Boolean = false) =
            DayBackup.due(BackupMemory().finished("ana", lastAt, partial), "ana", now, recording, metered, tz)
        val h = 3600.0
        assertTrue(DayBackup.due(BackupMemory(), "ana", noon, false, true, tz), "never synced")
        assertFalse(due(noon, noon + 7 * h), "already today")
        assertFalse(due(noon - 18 * h, noon), "yesterday evening: today's goes this evening")
        assertTrue(due(noon - 18 * h, noon + 5 * h), "17:00")
        assertTrue(due(noon - 25 * h, noon), "a whole day passed")
        assertFalse(due(noon - 25 * h, noon, recording = true), "never while skiing")
        assertTrue(due(noon - h, noon, partial = true), "Wi-Fi came")
        assertFalse(due(noon - h, noon, partial = true, metered = true))
        assertTrue(due(noon + 48 * h, noon), "clock moved back")
    }

    @Test
    fun revsFitTheServer() {
        val re = Regex("""\d{1,10}-\d{1,10}-[0-9a-f]{8}""")
        for (n in 0..200) assertTrue(re.matches(DayBackup.rev(day("a", n))))
        assertEquals(DayBackup.rev(day("a", 1)), DayBackup.rev(day("b", 1)))
    }
}
