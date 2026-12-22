package app.pistio.android.data

import android.app.NotificationManager
import android.content.Context
import app.pistio.android.Diag
import app.pistio.core.Coordinate
import app.pistio.core.PistioJson
import app.pistio.core.Time
import app.pistio.core.conditions.BriefingWords
import app.pistio.core.conditions.ConditionsAsk
import app.pistio.core.map.ResortInfo
import app.pistio.core.map.ResortMap
import app.pistio.core.presence.StayMemory
import app.pistio.core.presence.StayStep
import app.pistio.core.presence.Stays
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.Locale
import java.util.TimeZone

/**
 * Tells the server which ski area I'm staying at (never where I am), so the 7 AM weather briefing reaches this phone
 * while I'm there; and that I've left. Uses the fixes the app has anyway (presence checks, the open app): it asks for
 * none. The rules are shared ([Stays]). iOS: Pistio/Services/StayReporter.swift.
 */
class StayReporter(
    private val context: Context,
    private val server: PistioServer,
    private val scope: CoroutineScope,
    private val userId: () -> String,
    /** A real account (no guest, no store reviewer) with briefings on. */
    private val wanted: () -> Boolean,
    /** Background location and monitoring on: leaving is noticed. */
    private val monitored: () -> Boolean,
    private val area: (Coordinate, String?) -> ResortInfo?,
    private val map: suspend (ResortInfo) -> ResortMap?,
    private val token: () -> String?,
) {
    private val prefs = context.getSharedPreferences("stay", Context.MODE_PRIVATE)
    private val lock = Mutex()
    private var tried: Pair<Coordinate, Double>? = null

    var memory: StayMemory?
        get() = prefs.getString("memory", null)?.let { PistioJson.decodeStay(it) }
        private set(v) { prefs.edit().apply { if (v == null) remove("memory") else putString("memory", PistioJson.encodeStay(v)) }.apply() }

    private fun on() = wanted() && context.getSystemService(NotificationManager::class.java).areNotificationsEnabled()

    /** A fix from the open app: looked at every 10 minutes or 2 km. */
    fun passing(c: Coordinate, at: Double) {
        tried?.let { (last, t) -> if (Time.now() - t < 600 && last.distanceTo(c) < 2_000) return }
        if (!server.hasSession || token() == null) return
        tried = c to Time.now()
        scope.launch { seen(c, at) }
    }

    suspend fun seen(c: Coordinate, at: Double) = lock.withLock {
        val token = token()
        if (!server.hasSession || token == null || Time.now() - at > Stays.MAX_FIX_AGE_S) return@withLock
        val m = memory
        // A new push token counts as a new phone: the server is told again.
        val user = userId() + "|" + token.takeLast(8)
        val r = area(c, m?.area)
        val point = r?.let { Stays.point(ConditionsAsk.of(it, map(it)), m, it.id) }.orEmpty()
        when (Stays.step(m, user, r?.id, point, monitored(), at, on())) {
            StayStep.SEND -> if (r != null) send(token, r, StayMemory(user, r.id, point, monitored(), at))
            StayStep.LEAVE -> leave(token)
            StayStep.NONE -> Unit
        }
    }

    /** A setting or permission changed, or the server is reachable again: what no longer holds is taken back. */
    fun refresh() {
        scope.launch {
            lock.withLock {
                val m = memory ?: return@withLock
                val token = token()
                if (!server.hasSession || token == null) return@withLock
                if (m.leaving || !on() || (m.monitored && !monitored())) { tried = null; leave(token) }
            }
        }
    }

    private suspend fun send(token: String, r: ResortInfo, m: StayMemory) {
        val p = Stays.parse(m.point) ?: return
        runCatching {
            server.putStay(token, r, p, TimeZone.getDefault().id, BriefingWords.usesFahrenheit(Locale.getDefault().country), m.monitored, m.seenAt)
        }.onSuccess { memory = m; Diag.log("briefing", "stay", mapOf("area" to r.id, "monitored" to m.monitored, "alt" to p.alt)) }
            // Not told: nothing kept, so the next fix tries again.
            .onFailure { Diag.log("briefing", "stay_failed", mapOf("status" to PistioServer.status(it)), "warn") }
    }

    private suspend fun leave(token: String) {
        val m = memory ?: return
        memory = m.copy(leaving = true)
        runCatching { server.deleteStay(token) }
            .onSuccess { memory = null; Diag.log("briefing", "left", mapOf("area" to m.area)) }
            .onFailure { Diag.log("briefing", "left_failed", mapOf("status" to PistioServer.status(it)), "warn") }
    }
}
