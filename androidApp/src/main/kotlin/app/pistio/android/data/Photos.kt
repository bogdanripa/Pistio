package app.pistio.android.data

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL

/**
 * People's pictures (Google's, or one they uploaded to Pistio), downloaded once and kept in memory.
 * [version] ticks whenever a new one arrives, so the map can redraw its markers.
 */
object Photos {
    private val cache = LruCache<String, Bitmap>(80)
    private val failed = mutableSetOf<String>()
    private val lock = Mutex()
    private val _version = MutableStateFlow(0)
    val version: StateFlow<Int> = _version.asStateFlow()

    /** A server picture as a full URL ("/api/photos/..." lives on the Pistio server). */
    fun url(picture: String?): String? = when {
        picture.isNullOrBlank() -> null
        picture.startsWith("/") -> PistioServer.BASE + picture
        picture.startsWith("https://") -> picture
        else -> null
    }

    fun cached(picture: String?): Bitmap? = url(picture)?.let { cache.get(it) }

    suspend fun load(picture: String?): Bitmap? {
        val u = url(picture) ?: return null
        cache.get(u)?.let { return it }
        return lock.withLock {
            cache.get(u) ?: if (u in failed) null else withContext(Dispatchers.IO) {
                runCatching {
                    val c = URL(u).openConnection() as HttpURLConnection
                    c.connectTimeout = 10_000; c.readTimeout = 15_000
                    try { c.inputStream.use { BitmapFactory.decodeStream(it) } } finally { c.disconnect() }
                }.getOrNull()
            }?.also { cache.put(u, it); _version.value++ } ?: run { failed += u; null }
        }
    }

    /** Forget a picture (mine changed). */
    fun forget(picture: String?) { url(picture)?.let { cache.remove(it); failed -= it } }
}

/** The picture as an image for Compose, loading it if needed (null until it arrives, or without one). */
@Composable
fun rememberPhoto(picture: String?): ImageBitmap? {
    val v by Photos.version.collectAsState()
    LaunchedEffect(picture) { Photos.load(picture) }
    return remember(picture, v) { Photos.cached(picture)?.asImageBitmap() }
}

@Composable
private fun <T> remember(vararg keys: Any?, calc: () -> T): T = androidx.compose.runtime.remember(*keys, calculation = calc)
