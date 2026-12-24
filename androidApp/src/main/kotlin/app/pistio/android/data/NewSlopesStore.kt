package app.pistio.android.data

import android.content.Context
import app.pistio.android.Diag
import app.pistio.core.activity.SkiDay
import app.pistio.core.community.NewSlopes
import app.pistio.core.map.ResortMap
import app.pistio.core.net.UploadQueue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

/**
 * Stretches skied where the map has nothing ([NewSlopes]), sent once the day is finished so that missing slopes get found.
 * The very first one waits here until they've been told about it.
 */
class NewSlopesStore(context: Context, private val settings: Settings, private val uploads: UploadStore) {
    private val prefs = context.getSharedPreferences("newslopes", Context.MODE_PRIVATE)
    private val _waiting = MutableStateFlow(prefs.getString("waiting", null))
    /** What the first note is about: null once it was answered. */
    val waiting: StateFlow<String?> = _waiting.asStateFlow()

    suspend fun learn(day: SkiDay, map: ResortMap) {
        if (!settings.current.shareNewSlopes) return
        val body = withContext(Dispatchers.Default) { NewSlopes.body(day, map) } ?: return
        if (!settings.current.shareNewSlopes) return
        Diag.log("map", "off_map_runs", mapOf("told" to settings.current.newSlopesTold))
        if (settings.current.newSlopesTold) send(body) else keep(body)
    }

    /** The first note was closed: with OK, or with "Don't send". */
    fun answer(send: Boolean) {
        val body = _waiting.value
        settings.update { it.copy(newSlopesTold = true) }
        turn(send)
        if (send && body != null) send(body)
        keep(null)
    }

    /** The switch in Settings. Off: what still waits isn't sent either. */
    fun turn(on: Boolean) {
        settings.update { it.copy(shareNewSlopes = on) }
        Diag.log("map", "find_new_slopes", mapOf("on" to on))
        if (!on) { uploads.drop(setOf(UploadQueue.KIND_FOUND_RUNS)); keep(null) }
    }

    /** Signed out: what waits was that account's, and the next one is told too. */
    fun forget() {
        uploads.drop(setOf(UploadQueue.KIND_FOUND_RUNS)); keep(null)
        settings.update { it.copy(newSlopesTold = false) }
    }

    /** Debug builds: the note, for screenshots. */
    fun demo() { _waiting.value = "" }

    private fun send(body: String) { if (body.isNotEmpty()) uploads.add(UploadQueue.KIND_FOUND_RUNS, body, urgent = true) }
    private fun keep(body: String?) { _waiting.value = body; prefs.edit().putString("waiting", body).apply() }
}
