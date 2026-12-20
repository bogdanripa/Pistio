package app.pistio.android.data

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import app.pistio.android.Diag
import app.pistio.android.MainActivity
import app.pistio.android.R
import app.pistio.core.Coordinate
import app.pistio.core.PistioJson
import app.pistio.core.Time
import app.pistio.core.conditions.Conditions
import app.pistio.core.conditions.ConditionsQuery
import app.pistio.core.conditions.NotificationPrefs
import app.pistio.core.conditions.SnowPush
import app.pistio.core.map.SkiAreaCatalog
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject

/**
 * Conditions at ski areas (weather top and base, forecast, skier reports, webcams): asked only when the Conditions
 * panel or a resort page opens, or the app comes to the front at a ski area; kept on the phone, never polled.
 */
class ConditionsRepository(context: Context, private val server: PistioServer) {
    private val prefs = context.getSharedPreferences("conditions", Context.MODE_PRIVATE)
    private val _byKey = MutableStateFlow(restore())
    val byKey: StateFlow<Map<String, Conditions>> = _byKey.asStateFlow()
    private val _loading = MutableStateFlow<Set<String>>(emptySet())
    val loading: StateFlow<Set<String>> = _loading.asStateFlow()

    fun cached(q: ConditionsQuery): Conditions? = _byKey.value[q.key]

    suspend fun load(q: ConditionsQuery, force: Boolean = false) {
        val key = q.key
        if (!force && _byKey.value[key]?.isFresh(Time.now()) == true) return
        if (!server.hasSession || key in _loading.value) return
        _loading.value = _loading.value + key
        try {
            val c = server.conditions(q).copy(fetchedAt = Time.now())
            _byKey.value = _byKey.value + (key to c)
            save()
        } catch (e: Exception) {
            Diag.log("conditions", "load_failed", mapOf("status" to PistioServer.status(e)))
        } finally {
            _loading.value = _loading.value - key
        }
    }

    private fun restore(): Map<String, Conditions> = runCatching {
        val o = JSONObject(prefs.getString("cache", "{}") ?: "{}")
        o.keys().asSequence().mapNotNull { k -> PistioJson.decodeConditions(o.getString(k))?.let { k to it } }.toMap()
    }.getOrDefault(emptyMap())

    private fun save() {
        val o = JSONObject()
        _byKey.value.entries.sortedByDescending { it.value.fetchedAt }.take(12).forEach { o.put(it.key, PistioJson.encodeConditions(it.value)) }
        prefs.edit().putString("cache", o.toString()).apply()
    }
}

/** More > Notifications: one switch per kind, kept on the server (a copy here so it opens offline). */
class NotificationSettingsRepository(context: Context, private val server: PistioServer) {
    private val prefs = context.getSharedPreferences("notifyPrefs", Context.MODE_PRIVATE)
    private val _prefs = MutableStateFlow(prefs.getString("prefs", null)?.let { PistioJson.decodeNotificationPrefs(it) } ?: NotificationPrefs())
    val current: StateFlow<NotificationPrefs> = _prefs.asStateFlow()
    val failed = MutableStateFlow(false)

    suspend fun refresh() {
        if (!server.hasSession) return
        runCatching { server.notificationPrefs() }.getOrNull()?.let(::keep)
    }

    suspend fun set(key: String, on: Boolean) {
        val before = _prefs.value
        keep(before.with(key, on))
        runCatching { server.setNotificationPref(key, on) }
            .onSuccess { keep(it); failed.value = false }
            .onFailure { keep(before); failed.value = true }
    }

    private fun keep(p: NotificationPrefs) {
        _prefs.value = p
        prefs.edit().putString("prefs", PistioJson.encodeNotificationPrefs(p)).apply()
    }
}

/** The last fresh-snow push shown, for the "Fresh snow near you" row (two days). */
data class FreshSnow(val cm: Int, val areaName: String, val lat: Double, val lon: Double, val at: Double) {
    companion object {
        private const val CHANNEL = "snow"

        fun latest(context: Context): FreshSnow? {
            val p = context.getSharedPreferences("freshSnow", Context.MODE_PRIVATE)
            val at = p.getFloat("at", 0f).toDouble().takeIf { it > 0 } ?: p.getString("atS", null)?.toDoubleOrNull() ?: return null
            if (Time.now() - at > 48 * 3600) return null
            return FreshSnow(p.getInt("cm", 0), p.getString("name", "") ?: "", p.getString("lat", "0")!!.toDouble(), p.getString("lon", "0")!!.toDouble(), at)
        }

        /**
         * A silent kind=snow push: "35 cm of fresh snow at Sinaia", shown only when this phone was last seen within
         * radiusKm of the area (the server never knows where we are).
         */
        fun received(context: Context, data: Map<String, String>, last: Coordinate?) {
            if (!SnowPush.shouldShow(last, data)) { Diag.log("push", "snow_skipped", mapOf("located" to (last != null))); return }
            val cm = data["cm"]?.toIntOrNull() ?: return
            val lat = data["lat"]?.toDoubleOrNull() ?: return
            val lon = data["lon"]?.toDoubleOrNull() ?: return
            val name = data["areaName"].orEmpty()
            context.getSharedPreferences("freshSnow", Context.MODE_PRIVATE).edit()
                .putInt("cm", cm).putString("name", name).putString("lat", lat.toString()).putString("lon", lon.toString())
                .putString("atS", Time.now().toString()).apply()
            show(context, data["title"] ?: "$cm cm of fresh snow at $name", data["body"].orEmpty(), lat, lon, 31)
            Diag.log("push", "snow_shown", mapOf("cm" to cm))
        }

        /** Fresh snow or a season opening: tapping opens that resort's page. */
        fun show(context: Context, title: String, body: String, lat: Double?, lon: Double?, id: Int, areaName: String? = null) {
            val nm = context.getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "Snow and season", NotificationManager.IMPORTANCE_DEFAULT))
            val open = Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                .putExtra(EXTRA_RESORT, true)
                .apply { if (lat != null && lon != null) putExtra(EXTRA_LAT, lat).putExtra(EXTRA_LON, lon); areaName?.let { putExtra(EXTRA_AREA, it) } }
            val pi = PendingIntent.getActivity(context, id, open, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            val n = NotificationCompat.Builder(context, CHANNEL).setSmallIcon(R.drawable.ic_stat_ski)
                .setContentTitle(title).setContentText(body).setAutoCancel(true).setContentIntent(pi).build()
            runCatching { nm.notify(id, n) }
        }

        const val EXTRA_RESORT = "pistio.resortPage"
        const val EXTRA_LAT = "pistio.resortLat"
        const val EXTRA_LON = "pistio.resortLon"
        const val EXTRA_AREA = "pistio.resortArea"
    }
}

/** The world's ski areas (shared/catalog/skiareas.tsv, bundled as an asset): read once, on first use. */
object SkiAreas {
    @Volatile private var loaded: SkiAreaCatalog? = null
    fun catalog(context: Context): SkiAreaCatalog = loaded ?: synchronized(this) {
        loaded ?: runCatching { SkiAreaCatalog.parse(context.assets.open("skiareas.tsv").bufferedReader().readText()) }
            .getOrDefault(SkiAreaCatalog.EMPTY).also { loaded = it }
    }
}
