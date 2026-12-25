package app.pistio.android.data

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import app.pistio.android.Diag
import app.pistio.core.Time
import app.pistio.core.net.Backoff
import app.pistio.core.net.UploadQueue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Is there a connection? ConnectivityManager's default network, plus a developer switch that makes the app behave as
 * if there were none (`adb shell setprop debug.pistio.offline 1`, then relaunch): every call to Pistio's server and
 * to OpenStreetMap fails at once, as in airplane mode.
 */
object Connectivity {
    private val _online = MutableStateFlow(true)
    val online: StateFlow<Boolean> = _online.asStateFlow()
    /** Unmetered (Wi-Fi): map tiles are saved for offline only then. */
    @Volatile var unmetered = false
        private set
    private val backOnline = CopyOnWriteArrayList<() -> Unit>()
    @Volatile private var pathOnline = true

    /** Developer switch: behave as offline. Read once at start. */
    @Volatile var forcedOffline: Boolean = false
        private set

    val isOnline: Boolean get() = pathOnline && !forcedOffline

    fun onBackOnline(f: () -> Unit) { backOnline += f }

    fun start(context: Context) {
        forcedOffline = runCatching {
            @Suppress("PrivateApi")
            Class.forName("android.os.SystemProperties").getMethod("get", String::class.java, String::class.java)
                .invoke(null, "debug.pistio.offline", "0") as String
        }.getOrDefault("0") == "1"
        if (forcedOffline) Diag.log("net", "forced_offline")
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return
        val caps = cm.getNetworkCapabilities(cm.activeNetwork)
        update(caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true || caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true,
            caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) == true)
        runCatching {
            cm.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                override fun onCapabilitiesChanged(network: Network, c: NetworkCapabilities) =
                    update(c.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET), c.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED))
                override fun onLost(network: Network) = update(false, false)
            })
        }
    }

    private fun update(up: Boolean, unmetered: Boolean) {
        val was = isOnline
        pathOnline = up
        this.unmetered = unmetered
        _online.value = isOnline
        if (isOnline != was) {
            Diag.log("net", if (isOnline) "online" else "offline", mapOf("unmetered" to unmetered))
            if (isOnline) backOnline.forEach { runCatching { it() } }
        }
    }
}

/**
 * Uploads that wait for a connection (Shared [UploadQueue]): lift waits measured on the mountain today. Saved after
 * every change, so a relaunch neither loses nor repeats them. A batch goes about once an hour, at "Finish day", or
 * right away for live data, and only when online; failures back off (1 min to 30 min).
 */
class UploadStore(context: Context, private val server: PistioServer, private val scope: CoroutineScope) {
    private val queue = UploadQueue(intervalS = 3600.0, maxItems = 1000, maxAgeS = 12 * 3600.0)
    private val file = File(context.filesDir, "sync/uploads.json")
    private val lock = Mutex()
    private val _pending = MutableStateFlow(0)
    val pending: StateFlow<Int> = _pending.asStateFlow()
    /** Each upload's answer (HTTP status, 0 for none), for whoever queued it (quick messages mark theirs sent). */
    @Volatile var onResult: (app.pistio.core.net.Upload, Int) -> Unit = { _, _ -> }

    init {
        queue.load(runCatching { file.readText() }.getOrNull())
        _pending.value = queue.size
        Connectivity.onBackOnline { tick() }
        scope.launch { while (true) { delay(60_000); drain() } }
    }

    fun add(kind: String, body: String, urgent: Boolean) {
        if (DemoSwitch.reel) return
        scope.launch {
            // Without waiting for a batch on its way (it goes through its own list): a sign-out meanwhile must find it.
            queue.add(kind, body, Time.now(), urgent); save()
            drain()
        }
    }

    /** Signed out: what these [kinds] still had to send goes. On the main thread, like everything here. */
    fun drop(kinds: Set<String>) { queue.drop(kinds); save() }

    /** "Finish day": send the day's uploads at the next chance. */
    fun finishDay() {
        scope.launch {
            lock.withLock { queue.requestFlush(); save() }
            drain()
        }
    }

    fun tick() { scope.launch { drain() } }

    private suspend fun drain() = lock.withLock {
        if (!server.hasSession || !queue.due(Time.now(), Connectivity.isOnline)) return@withLock
        var sent = 0
        for (u in queue.begin(Time.now())) {
            if (!queue.has(u)) continue
            val status = server.post(path(u.kind), u.body)
            runCatching { onResult(u, status) }
            if (status in 200..299) sent++
            if (!queue.result(u, status, Time.now())) {
                Diag.log("sync", "upload_paused", mapOf("status" to status, "left" to queue.size,
                    "retryInS" to queue.backoff.waitS(Time.now()).toInt()), if (Backoff.isTransient(status)) "debug" else "warn")
                break
            }
        }
        queue.end(Time.now())
        save()
        if (sent > 0) Diag.log("sync", "uploaded", mapOf("n" to sent, "left" to queue.size))
    }

    private fun save() {
        _pending.value = queue.size
        runCatching {
            file.parentFile?.mkdirs()
            val tmp = File(file.parentFile, "uploads.json.tmp")
            tmp.writeText(queue.encode())
            tmp.renameTo(file)
        }
    }

    private fun path(kind: String): String = when (kind) {
        UploadQueue.KIND_QUEUES -> "/api/queues"
        else -> "/api/$kind"
    }
}
