package app.pistio.wear

import android.content.Context
import android.net.Uri
import app.pistio.core.PistioJson
import app.pistio.core.i18n.Lang
import app.pistio.core.watch.WatchPaths
import app.pistio.core.watch.WatchState
import com.google.android.gms.wearable.DataMapItem
import com.google.android.gms.wearable.Wearable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.tasks.await

/** The watch's view of the phone: latest [WatchState] in, voice requests and actions out. */
object PhoneLink {
    private val _state = MutableStateFlow(WatchState())
    val state: StateFlow<WatchState> = _state.asStateFlow()
    private val _connected = MutableStateFlow(true)
    val connected: StateFlow<Boolean> = _connected.asStateFlow()

    fun accept(item: com.google.android.gms.wearable.DataItem) {
        if (item.uri.path != WatchPaths.STATE) return
        val json = DataMapItem.fromDataItem(item).dataMap.getString("json") ?: return
        runCatching { PistioJson.decodeWatchState(json) }.getOrNull()?.let { _state.value = it }
    }

    /** Reads the last state the phone published (e.g. when the app opens). */
    suspend fun refresh(context: Context) {
        runCatching {
            val items = Wearable.getDataClient(context).getDataItems(Uri.parse("wear://*${WatchPaths.STATE}")).await()
            items.forEach { accept(it) }
            items.release()
        }
        _connected.value = runCatching { Wearable.getNodeClient(context).connectedNodes.await().isNotEmpty() }.getOrDefault(false)
    }

    suspend fun sendVoice(context: Context, text: String) = send(context, WatchPaths.VOICE, text)

    suspend fun sendAction(context: Context, action: String) = send(context, WatchPaths.ACTION, action)

    private suspend fun send(context: Context, path: String, text: String): Boolean = runCatching {
        val nodes = Wearable.getNodeClient(context).connectedNodes.await()
        nodes.forEach { Wearable.getMessageClient(context).sendMessage(it.id, path, text.encodeToByteArray()).await() }
        nodes.isNotEmpty()
    }.getOrDefault(false).also { _connected.value = it }
}

/** The watch talks in the phone app's language; until the phone says which, in the watch's own. */
internal fun WatchState.t(en: String, ro: String): String =
    if (Lang.fromTag(lang ?: java.util.Locale.getDefault().toLanguageTag()) == Lang.RO) ro else en
