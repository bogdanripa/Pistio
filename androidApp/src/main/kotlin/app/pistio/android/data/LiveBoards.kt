package app.pistio.android.data

import android.content.Context
import app.pistio.android.Diag
import app.pistio.core.Time
import app.pistio.core.live.LiveBoard
import app.pistio.core.live.LiveBoardCache
import app.pistio.core.net.Backoff
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * What each resort says is open. The ski area on the map is asked about while the app runs, others when their page
 * opens. The last answer about the ski area on the map stays on the phone, for when there's no signal on the mountain.
 */
class LiveBoards(context: Context, private val server: PistioServer) {
    private val prefs = context.getSharedPreferences("liveBoard", Context.MODE_PRIVATE)
    private val _byArea = MutableStateFlow(restore())
    val byArea: StateFlow<Map<String, LiveBoardCache>> = _byArea.asStateFlow()
    private val backoff = Backoff(baseS = 120.0, maxS = 900.0)
    /** Being asked right now: an area that opens is asked about at once, and the regular round may come at the same moment. */
    private val asking = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    fun of(area: String?): LiveBoard? = _byArea.value[area]?.board

    /**
     * Asks about [area] when it's time. [here]: I'm at that ski area, which is all the server hears about where I am.
     * [looking]: the app is on screen or guiding. [keep]: it's the area on the map.
     */
    suspend fun refresh(area: String, here: Boolean, looking: Boolean, keep: Boolean) {
        val now = Time.now()
        if (!server.hasSession || !Connectivity.isOnline || !backoff.ready(now)) return
        if (!LiveBoardCache.due(_byArea.value[area], area, here, looking, now)) return
        val ask = "$area $here"
        if (!asking.add(ask)) return
        val (status, body) = try { server.liveBoard(area, here) ?: return } finally { asking.remove(ask) }
        if (status in 200..299) {
            backoff.succeeded()
            show(LiveBoardCache(area, body, now))
            if (keep) prefs.edit().putString("area", area).putString("body", body).putLong("atS", now.toLong()).apply()
            val board = of(area)
            Diag.log("live", "board", mapOf("area" to area, "here" to here, "known" to (board != null), "closed" to board?.closedWays(now)?.size))
        } else if (status != 401 && backoff.failed(now)) {
            Diag.log("live", "board_unavailable", mapOf("status" to status), if (Backoff.isTransient(status)) "debug" else "warn")
        }
    }

    /** Also for the instrumented UI tests: an answer as if just fetched. */
    fun show(c: LiveBoardCache) { _byArea.value = _byArea.value + (c.area to c) }

    private fun restore(): Map<String, LiveBoardCache> {
        val area = prefs.getString("area", null) ?: return emptyMap()
        return mapOf(area to LiveBoardCache(area, prefs.getString("body", "").orEmpty(), prefs.getLong("atS", 0).toDouble()))
    }
}
