package app.pistio.android

import androidx.test.ext.junit.runners.AndroidJUnit4
import app.pistio.android.data.DayBackupStore
import app.pistio.android.data.LogbookRepository
import app.pistio.core.Coordinate
import app.pistio.core.TrackPoint
import app.pistio.core.activity.SkiDay
import app.pistio.core.activity.TrackSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** No day is ever lost between Finish, the Logbook's files and the next launch. */
@RunWith(AndroidJUnit4::class)
class LogbookSafetyTest {
    private val root = File(T.ctx.cacheDir, "logbook-test-${System.nanoTime()}").apply { mkdirs() }
    private fun open() = LogbookRepository(root, CoroutineScope(Dispatchers.Main))
    private fun day(n: Int) = SkiDay.create(null, TrackSource.RECORDED, null,
        (0 until 60).map { TrackPoint(1_797_000_000.0 + n * 86_400 + it * 10, Coordinate(45.59 + it * 1e-4, 25.55), 1500.0 - it, 5.0, 8.0) })

    @Test fun aDayFiledBeforeTheIndexWasRead_hidesNothing() = runBlocking {
        open().add(listOf(day(1), day(2)))
        val again = open()
        assertTrue(again.add(listOf(day(3))))
        assertEquals(3, again.days.value.size)
        assertEquals(3, open().also { it.ready() }.days.value.size)
    }

    @Test fun anUnreadableIndex_isRebuiltFromTheDays() = runBlocking {
        open().add(listOf(day(1), day(2)))
        File(root, "logbook/index.json").writeText("[{\"id\":\"half a fi")
        assertEquals(2, open().also { it.ready() }.days.value.size)
        File(root, "logbook/index.json").delete()
        assertEquals(2, open().also { it.ready() }.days.value.size)
    }

    @Test fun aDeletedDay_staysDeleted_andARestoredOneIsTheSame() = runBlocking {
        val book = open()
        val d = day(1)
        book.add(listOf(d, day(2)))
        book.remove(d.id)
        assertEquals(1, open().also { it.ready() }.days.value.size)
        assertTrue(book.restore(d))
        assertEquals(d, open().day(d.id))
    }

    @Test fun deflate_goesBothWays() {
        val data = ByteArray(200_000) { (it % 97).toByte() }
        assertArrayEquals(data, DayBackupStore.inflate(DayBackupStore.deflate(data)))
    }
}
