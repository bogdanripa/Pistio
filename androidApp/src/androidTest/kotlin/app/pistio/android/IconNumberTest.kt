package app.pistio.android

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.pistio.android.data.Channels
import app.pistio.android.data.PushRegistrar
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** The number on the app's icon: only what waits in Pistio counts (phones add up the notifications whose channel may). */
@RunWith(AndroidJUnit4::class)
class IconNumberTest {
    private val nm get() = T.ctx.getSystemService(NotificationManager::class.java)
    /** Without the header Android itself adds over two or more. */
    private fun inShade() = nm.activeNotifications.filter { it.notification.flags and Notification.FLAG_GROUP_SUMMARY == 0 }
    private fun counted() = inShade().filter { nm.getNotificationChannel(it.notification.channelId).canShowBadge() }.map { it.notification.channelId }
    private fun shown(n: Int) { repeat(50) { if (inShade().size == n) return; Thread.sleep(100) }; assertEquals(n, inShade().size) }

    @Before fun allowed() {
        if (android.os.Build.VERSION.SDK_INT >= 33) T.shell("pm grant ${T.PKG} android.permission.POST_NOTIFICATIONS")
        nm.cancelAll()
        shown(0)
    }
    @After fun clean() = nm.cancelAll()

    /** What a phone updating from build 57 or older has: an event's notification on a channel that counts. */
    @Test fun oldChannelsMoveAndTheirForgottenNotificationsGo() {
        nm.createNotificationChannel(NotificationChannel("events", "Events", NotificationManager.IMPORTANCE_LOW))
        nm.notify(1, Notification.Builder(T.ctx, "events").setSmallIcon(R.drawable.ic_stat_ski).setContentTitle("New events").build())
        shown(1)
        assertEquals(listOf("events"), counted())
        Channels.moveOld(T.ctx)
        shown(0)
        assertNull(nm.getNotificationChannel("events"))
        val moved = nm.getNotificationChannel(Channels.EVENTS)
        assertFalse(moved.canShowBadge())
        assertEquals("what the skier chose stays", NotificationManager.IMPORTANCE_LOW, moved.importance)
    }

    @Test fun anAnsweredRequestLeavesTheShade() {
        nm.createNotificationChannel(NotificationChannel(PushRegistrar.CHANNEL, "Friend requests", NotificationManager.IMPORTANCE_DEFAULT))
        for (id in listOf("a", "b")) nm.notify("friend-$id".hashCode(),
            Notification.Builder(T.ctx, PushRegistrar.CHANNEL).setSmallIcon(R.drawable.ic_stat_ski).setContentTitle(id).build())
        shown(2)
        assertEquals("requests count", 2, counted().size)
        val posted = inShade().minOf { it.postTime }
        // The server was asked before they came: its answer says nothing about them.
        T.c.push.requestsAnswered(emptySet(), posted - 1)
        Thread.sleep(500)
        assertEquals(2, inShade().size)
        T.c.push.requestsAnswered(setOf("b"), System.currentTimeMillis() + 1)
        shown(1)
        assertTrue(inShade().single().id == "friend-b".hashCode())
    }

    @Test fun aSeasonOpeningIsShownButDoesNotCount() {
        T.c.push.received(mapOf("kind" to "season", "title" to "The season opens", "body" to "x"))
        shown(1)
        assertEquals(emptyList<String>(), counted())
    }
}
