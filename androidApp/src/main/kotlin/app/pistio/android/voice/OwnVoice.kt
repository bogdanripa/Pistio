package app.pistio.android.voice

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.app.ActivityManager
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.Build
import app.pistio.android.BuildConfig
import app.pistio.android.Diag
import app.pistio.android.data.Connectivity
import app.pistio.core.i18n.Lang
import app.pistio.core.voice.VoiceDownload
import app.pistio.core.voice.VoiceFile
import app.pistio.core.voice.VoiceShape
import app.pistio.core.voice.VoiceText
import kotlin.math.abs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.nio.LongBuffer
import java.security.MessageDigest
import java.text.Normalizer

/**
 * Pistio's own voice (Supertonic 3, "Woman 4"): downloaded once ([VoiceDownload] says when), then it speaks without
 * signal, all on the phone. Until it's here, or when a sentence takes too long, the phone's own voice speaks.
 */
class OwnVoice(private val context: Context, private val scope: CoroutineScope) {
    private val folder = File(context.noBackupFilesDir, "voice")
    private val versionFile = File(folder, "version")
    private val prefs = context.getSharedPreferences("voice", Context.MODE_PRIVATE)
    private val engine = VoiceEngine(folder)
    private val _ready = MutableStateFlow(versionFile.exists())
    val ready: StateFlow<Boolean> = _ready.asStateFlow()
    private var download: Job? = null
    private var unload: Job? = null
    private var lastTry = 0L

    init { Connectivity.onBackOnline { check() } }

    /** Pistio has said something, in whatever voice. */
    fun spoke() {
        if (!prefs.getBoolean("heardPistio", false)) prefs.edit().putBoolean("heardPistio", true).apply()
        check()
    }

    /** The sentence as a sound file; null when the phone's own voice should say it. */
    suspend fun sound(text: String, languageTag: String): File? {
        if (!_ready.value) return null
        unload?.cancel()
        val started = System.nanoTime()
        val prepared = VoiceText.prepare(Normalizer.normalize(text, Normalizer.Form.NFKD), Lang.fromTag(languageTag))
        // Not a child of the caller: a sentence that takes too long finishes on its own and is dropped.
        val making = scope.async(Dispatchers.Default) { runCatching { engine.speak(prepared, context.cacheDir) } }
        val made = withTimeoutOrNull((VoiceDownload.PATIENCE * 1000).toLong()) { making.await() }
        unload = scope.launch(Dispatchers.Default) {
            delay((VoiceDownload.KEEP_LOADED * 1000).toLong())
            engine.unload()
        }
        val ms = (System.nanoTime() - started) / 1_000_000
        if (made == null) {
            Diag.log("voice", "own_too_slow", mapOf("ms" to ms, "memory_mb" to memoryMb()))
            return null
        }
        made.exceptionOrNull()?.let {
            // A pack that can't be read is worth nothing: back to the phone's voice, and a fresh download later.
            Diag.log("voice", "own_failed", mapOf("error" to it.javaClass.simpleName), level = "error")
            remove()
            return null
        }
        return made.getOrNull()?.also {
            Diag.log("voice", "own", mapOf("ms" to ms, "sound_ms" to (it.length() - 44) / 2 * 1000 / VoiceShape.SAMPLE_RATE, "memory_mb" to memoryMb()))
        }
    }

    fun check() {
        // The library that runs it is only in the app for 64-bit ARM phones.
        if (download?.isActive == true || Build.SUPPORTED_ABIS.firstOrNull() != "arm64-v8a") return
        if (System.currentTimeMillis() - lastTry < VoiceDownload.RETRY_AFTER * 1000) return
        if (_ready.value) {
            if (!Connectivity.isOnline) return
            lastTry = System.currentTimeMillis()
            download = scope.launch(Dispatchers.IO) { runCatching { dropIfSwitchedOff() } }
            return
        }
        val memory = ActivityManager.MemoryInfo().also { context.getSystemService(ActivityManager::class.java).getMemoryInfo(it) }.totalMem
        val battery = context.getSystemService(BatteryManager::class.java)
            ?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)?.takeIf { it in 0..100 }
        if (VoiceDownload.waitsFor(memory, prefs.getBoolean("heardPistio", false), onWifi(), battery) != null) return
        lastTry = System.currentTimeMillis()
        download = scope.launch(Dispatchers.IO) {
            runCatching { fetch() }.onFailure { Diag.log("voice", "download_cut", mapOf("error" to it.javaClass.simpleName)) }
        }
    }

    private suspend fun remove() {
        _ready.value = false
        lastTry = System.currentTimeMillis()
        engine.unload()
        folder.deleteRecursively()
    }

    private suspend fun dropIfSwitchedOff() {
        val c = open(VoiceDownload.URL)
        val off = try { c.responseCode == 200 && VoiceDownload.off(c.inputStream.bufferedReader().readText()) } finally { c.disconnect() }
        if (!off) return
        Diag.log("voice", "switched_off")
        remove()
    }

    private fun onWifi(): Boolean {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return false
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        return Connectivity.isOnline && caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
    }

    private fun fetch() {
        val c = open(VoiceDownload.URL)
        val pack = try {
            if (c.responseCode != 200) return
            VoiceDownload.pack(c.inputStream.bufferedReader().readText(), testBuild = BuildConfig.DEBUG) ?: return
        } finally { c.disconnect() }
        Diag.log("voice", "download", mapOf("version" to pack.version, "bytes" to pack.bytes))
        folder.mkdirs()
        // A file already here comes from a download that was cut off.
        if (!pack.files.all { matches(File(folder, it.name), it.sha256) || fetch(it) }) return
        versionFile.writeText(pack.version.toString())
        _ready.value = true
        Diag.log("voice", "downloaded", mapOf("version" to pack.version))
    }

    private fun fetch(f: VoiceFile): Boolean {
        val part = File(folder, f.name + ".part")
        val c = open(f.url)
        try {
            if (c.responseCode != 200) return false
            c.inputStream.use { from ->
                part.outputStream().use { to ->
                    val piece = ByteArray(1 shl 16)
                    while (true) {
                        val n = from.read(piece)
                        if (n < 0) break
                        // Off the Wi-Fi halfway: this file starts again next time.
                        if (!onWifi()) { part.delete(); return false }
                        to.write(piece, 0, n)
                    }
                }
            }
        } finally { c.disconnect() }
        if (!matches(part, f.sha256)) {
            Diag.log("voice", "download_bad", mapOf("file" to f.name), level = "error")
            part.delete()
            return false
        }
        return part.renameTo(File(folder, f.name))
    }

    private fun open(url: String) = (URL(url).openConnection() as HttpURLConnection).apply { connectTimeout = 15_000; readTimeout = 30_000 }

    private fun matches(f: File, sha256: String): Boolean {
        if (!f.exists()) return false
        val d = MessageDigest.getInstance("SHA-256")
        f.inputStream().use { s ->
            val piece = ByteArray(1 shl 16)
            while (true) { val n = s.read(piece); if (n < 0) break; d.update(piece, 0, n) }
        }
        return d.digest().joinToString("") { "%02x".format(it) } == sha256
    }

    private fun memoryMb(): Long = android.os.Debug.MemoryInfo().also { android.os.Debug.getMemoryInfo(it) }.totalPss / 1024L
}

/**
 * The voice itself: four models that turn letters into sound. The steps are those of the `supertonic` Python package
 * (MIT, Supertone Inc.). One sentence at a time.
 */
internal class VoiceEngine(private val folder: File) {
    private class Loaded(
        val env: OrtEnvironment, val duration: OrtSession, val text: OrtSession, val vector: OrtSession, val vocoder: OrtSession,
        val style: OnnxTensor, val rhythm: OnnxTensor, val letters: IntArray,
    ) : AutoCloseable {
        override fun close() { listOf(style, rhythm, duration, text, vector, vocoder).forEach { it.close() } }
    }

    private val one = Mutex()
    private var loaded: Loaded? = null
    private var turn = 0

    suspend fun unload() = one.withLock { loaded?.close(); loaded = null }

    /** Writes a WAV file in [dir], 16 bits, one channel. */
    suspend fun speak(prepared: String, dir: File): File = one.withLock {
        val v = loaded ?: load().also { loaded = it }
        val used = ArrayList<AutoCloseable>()
        fun floats(x: FloatArray, vararg shape: Long) = OnnxTensor.createTensor(v.env, FloatBuffer.wrap(x), shape).also { used += it }
        fun run(s: OrtSession, inputs: Map<String, OnnxTensor>): OnnxTensor = s.run(inputs).also { used += it }[0] as OnnxTensor
        try {
            val ids = VoiceText.ids(prepared, v.letters)
            val n = ids.size.toLong()
            check(n > 0) { "nothing to say" }
            val textIds = OnnxTensor.createTensor(v.env, LongBuffer.wrap(ids), longArrayOf(1, n)).also { used += it }
            val textMask = floats(FloatArray(ids.size) { 1f }, 1, 1, n)
            val seconds = run(v.duration, mapOf("text_ids" to textIds, "style_dp" to v.rhythm, "text_mask" to textMask)).floatBuffer.get(0) / VoiceShape.SPEED
            check(seconds > 0 && seconds < 60) { "odd length" }
            val emb = run(v.text, mapOf("text_ids" to textIds, "style_ttl" to v.style, "text_mask" to textMask))
            val blocks = VoiceShape.blocks(seconds)
            var latent = floats(VoiceShape.noise(VoiceShape.CHANNELS * blocks), 1, VoiceShape.CHANNELS.toLong(), blocks.toLong())
            val latentMask = floats(FloatArray(blocks) { 1f }, 1, 1, blocks.toLong())
            val total = floats(floatArrayOf(VoiceShape.STEPS.toFloat()), 1)
            for (step in 0 until VoiceShape.STEPS) {
                latent = run(v.vector, mapOf(
                    "noisy_latent" to latent, "text_emb" to emb, "style_ttl" to v.style, "text_mask" to textMask,
                    "latent_mask" to latentMask, "current_step" to floats(floatArrayOf(step.toFloat()), 1), "total_step" to total,
                ))
            }
            val sound = run(v.vocoder, mapOf("latent" to latent)).floatBuffer
            val spoken = FloatArray(minOf(sound.remaining(), (seconds * VoiceShape.SAMPLE_RATE).toInt())).also { sound.get(it) }
            val piece = VoiceShape.PIECE
            val peaks = FloatArray((spoken.size + piece - 1) / piece) { i ->
                (i * piece until minOf((i + 1) * piece, spoken.size)).maxOf { abs(spoken[it]) }
            }
            val cut = checkNotNull(VoiceShape.cut(peaks)) { "silence" }
            val first = cut.from * piece
            val samples = minOf(cut.until * piece, spoken.size) - first
            val out = ByteBuffer.allocate(44 + samples * 2).order(ByteOrder.LITTLE_ENDIAN)
            out.put("RIFF".toByteArray()).putInt(36 + samples * 2).put("WAVEfmt ".toByteArray()).putInt(16).putShort(1).putShort(1)
                .putInt(VoiceShape.SAMPLE_RATE).putInt(VoiceShape.SAMPLE_RATE * 2).putShort(2).putShort(16).put("data".toByteArray()).putInt(samples * 2)
            repeat(samples) { out.putShort(((spoken[first + it] * cut.gain).coerceIn(-1f, 1f) * 32_767).toInt().toShort()) }
            // A name of its own: the last sentence's file may still be playing.
            val file = File(dir, "say-${turn++ % 4}.wav")
            file.writeBytes(out.array())
            file
        } finally { used.asReversed().forEach { it.close() } }
    }

    private fun load(): Loaded {
        val env = OrtEnvironment.getEnvironment()
        val options = OrtSession.SessionOptions().apply { setIntraOpNumThreads(2) }
        fun session(name: String) = env.createSession(File(folder, name).path, options)
        val voice = FloatArray(VoiceShape.STYLE + VoiceShape.RHYTHM)
        val bytes = File(folder, VoiceDownload.VOICE).readBytes()
        check(bytes.size == voice.size * 4) { "voice file" }
        ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().get(voice)
        val table = ByteBuffer.wrap(File(folder, VoiceDownload.LETTERS).readBytes()).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        return Loaded(
            env, session(VoiceDownload.DURATION), session(VoiceDownload.TEXT), session(VoiceDownload.VECTOR), session(VoiceDownload.VOCODER),
            OnnxTensor.createTensor(env, FloatBuffer.wrap(voice, 0, VoiceShape.STYLE).slice(), longArrayOf(1, 50, 256)),
            OnnxTensor.createTensor(env, FloatBuffer.wrap(voice, VoiceShape.STYLE, VoiceShape.RHYTHM).slice(), longArrayOf(1, 8, 16)),
            IntArray(table.remaining()) { table.get(it).toInt() },
        )
    }
}
