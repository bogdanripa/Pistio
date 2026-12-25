package app.pistio.android.data

import app.pistio.core.net.ServerApi
import app.pistio.core.net.UploadQueue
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
import app.pistio.core.conditions.CachedConditions
import app.pistio.core.conditions.ConditionsAsk
import app.pistio.core.conditions.ResortConditions
import app.pistio.core.notify.NotifyPrefs
import app.pistio.core.notify.NotifyType
import app.pistio.core.notify.SnowNotice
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
    private var cache: Map<String, CachedConditions> = restore()
    private val _byKey = MutableStateFlow(cache.mapValues { it.value.c })
    val byKey: StateFlow<Map<String, ResortConditions>> = _byKey.asStateFlow()
    private val _loading = MutableStateFlow<Set<String>>(emptySet())
    val loading: StateFlow<Set<String>> = _loading.asStateFlow()

    fun cached(q: ConditionsAsk): ResortConditions? = _byKey.value[q.key]

    /** Instrumented UI tests only (no server session on the emulator): conditions shown as if just loaded. Memory only. */
    @androidx.annotation.VisibleForTesting
    fun showForTest(q: ConditionsAsk, c: ResortConditions) {
        cache = cache + (q.key to CachedConditions(c, Time.now()))
        _byKey.value = cache.mapValues { it.value.c }
    }

    suspend fun load(q: ConditionsAsk, force: Boolean = false) {
        val key = q.key
        if (!force && cache[key]?.isFresh(Time.now()) == true) return
        if (!server.hasSession || key in _loading.value) return
        _loading.value = _loading.value + key
        try {
            val c = server.conditions(q)
            cache = cache + (key to CachedConditions(c, Time.now()))
            _byKey.value = cache.mapValues { it.value.c }
            save()
        } catch (e: Exception) {
            Diag.log("conditions", "load_failed", mapOf("status" to PistioServer.status(e)))
        } finally {
            _loading.value = _loading.value - key
        }
    }

    private fun restore(): Map<String, CachedConditions> = runCatching {
        val o = JSONObject(prefs.getString("cache2", "{}") ?: "{}")
        o.keys().asSequence().mapNotNull { k -> PistioJson.decodeCachedConditions(o.getString(k))?.let { k to it } }.toMap()
    }.getOrDefault(emptyMap())

    private fun save() {
        val o = JSONObject()
        cache.entries.sortedByDescending { it.value.fetchedAt }.take(12).forEach { o.put(it.key, PistioJson.encodeCachedConditions(it.value)) }
        prefs.edit().putString("cache2", o.toString()).apply()
    }
}

/** More > Notifications: one switch per kind, kept on the server (a copy here so it opens offline). */
class NotificationSettingsRepository(context: Context, private val server: PistioServer,
                                     /** The switches I flipped, until the server has heard. */
                                     private val actions: UploadStore) {
    private val prefs = context.getSharedPreferences("notifyPrefs", Context.MODE_PRIVATE)
    private val _prefs = MutableStateFlow(prefs.getString("prefs", null)?.let { PistioJson.decodeNotificationPrefs(it) } ?: NotifyPrefs())
    val current: StateFlow<NotifyPrefs> = _prefs.asStateFlow()

    suspend fun refresh() {
        if (!server.hasSession) return
        runCatching { server.notificationPrefs() }.getOrNull()?.let { keep(it.withWaiting(actions.bodies(UploadQueue.KIND_SWITCH))) }
    }

    fun set(type: NotifyType, on: Boolean) {
        keep(_prefs.value.with(type, on))
        actions.add(UploadQueue.KIND_SWITCH, ServerApi.setNotificationPref(type.key, on).body.orEmpty(), urgent = true)
    }

    private fun keep(p: NotifyPrefs) {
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
        fun received(context: Context, data: Map<String, String>, last: Coordinate?, lastAt: Double?, enabled: Boolean = true) {
            if (!SnowNotice.shouldShow(data, last, lastAt, Time.now(), enabled)) { Diag.log("push", "snow_skipped", mapOf("located" to (last != null))); return }
            val cm = data["cm"]?.toIntOrNull() ?: return
            val lat = data["lat"]?.toDoubleOrNull() ?: return
            val lon = data["lon"]?.toDoubleOrNull() ?: return
            val name = data["areaName"].orEmpty()
            context.getSharedPreferences("freshSnow", Context.MODE_PRIVATE).edit()
                .putInt("cm", cm).putString("name", name).putString("lat", lat.toString()).putString("lon", lon.toString())
                .putString("atS", Time.now().toString()).apply()
            show(context, data["title"] ?: texts.cmOfFreshSnowAt(cm = cm, name = name), data["body"].orEmpty(), lat, lon, 31)
            Diag.log("push", "snow_shown", mapOf("cm" to cm))
        }

        /** Fresh snow or a season opening: tapping opens that resort's page. */
        fun show(context: Context, title: String, body: String, lat: Double?, lon: Double?, id: Int, areaName: String? = null) {
            val nm = context.getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(NotificationChannel(CHANNEL, texts.snowAndSeason, NotificationManager.IMPORTANCE_DEFAULT))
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
