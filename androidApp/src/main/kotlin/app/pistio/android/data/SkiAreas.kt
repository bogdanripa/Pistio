package app.pistio.android.data

import android.content.Context
import app.pistio.android.Diag
import app.pistio.core.Time
import app.pistio.core.map.AreaRequests
import app.pistio.core.map.SkiAreaCatalog
import app.pistio.core.map.SkiAreaList
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/** The world's ski areas ([SkiAreaList]): read once, on first use, and kept up to date from the server. */
object SkiAreas {
    @Volatile private var loaded: SkiAreaList? = null
    private val refreshing = Mutex()

    fun catalog(context: Context): SkiAreaCatalog = list(context).catalog

    private fun list(context: Context): SkiAreaList = loaded ?: synchronized(this) {
        loaded ?: run {
            val dir = File(context.filesDir, "catalog")
            fun saved(name: String) = runCatching { File(dir, name).readText() }.getOrNull()
            SkiAreaList({ runCatching { context.assets.open("skiareas.tsv").bufferedReader().use { it.readText() } }.getOrNull() },
                saved(SkiAreaList.LIST), saved(SkiAreaList.VERSION)) { file, text -> File(dir, file).writeWhole(text) }
        }.also { loaded = it }
    }

    /** The app came to the front: gets the newest list if a day has passed, quietly. */
    suspend fun refresh(context: Context) {
        if (!refreshing.tryLock()) return
        try {
            withContext(Dispatchers.IO) {
                val list = list(context)
                if (!list.due(Connectivity.isOnline, Time.now())) return@withContext
                val result = runCatching { ask(list) }.getOrDefault("failed")
                Diag.log("area", "list", mapOf("result" to result, "areas" to list.catalog.areas.size), if (result == "new" || result == "same") "info" else "warn")
            }
        } finally { refreshing.unlock() }
    }

    private fun ask(list: SkiAreaList): String {
        val conn = URL(SkiAreaList.ADDRESS).openConnection() as HttpURLConnection
        conn.connectTimeout = 5_000
        conn.readTimeout = AreaRequests.FILE_TIMEOUT_S * 1000
        conn.useCaches = false
        conn.setRequestProperty("User-Agent", ResortRepository.USER_AGENT)
        list.etag?.let { conn.setRequestProperty("If-None-Match", it) }
        return when (conn.responseCode) {
            200 -> {
                val text = conn.inputStream.bufferedReader().use { it.readText() }
                if (list.received(text, conn.getHeaderField("ETag"), Time.now())) "new" else "unusable"
            }
            304 -> { list.unchanged(Time.now()); "same" }
            else -> "failed"
        }
    }
}
