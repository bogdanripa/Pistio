package app.pistio.core.voice

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/** One file of Pistio's own voice. [sha256] in lower-case hex: a file that differs is never used. */
@Serializable
data class VoiceFile(val name: String, val url: String, val bytes: Long, val sha256: String)

/**
 * What there is to download: https://pistioapp.com/voice/1.json. Taking the file off the site stops new downloads.
 * [everyone] false: only test builds (TestFlight, developer builds) take it.
 */
@Serializable
data class VoicePack(val version: Int, val everyone: Boolean = false, val files: List<VoiceFile>) {
    val bytes: Long get() = files.sumOf { it.bytes }
}

/**
 * When Pistio's own voice may be downloaded (Bogdan, 24 Dec 2026): once the skier has heard Pistio speak, on Wi-Fi,
 * with more than 70% of battery. Until it's there the phone's own voice speaks.
 */
object VoiceDownload {
    /** The number is the format the apps read; the voice's own version is inside. */
    const val URL = "https://pistioapp.com/voice/1.json"
    const val BATTERY_ABOVE = 70
    /** The voice takes some 370 MB of memory while it speaks. Phones sold as 4 GB report a little less. */
    const val MIN_MEMORY = 3_500_000_000L
    /** A sentence not ready after this long (s) is said by the phone's own voice. */
    const val PATIENCE = 3.0
    /** The voice leaves the memory after this long (s) without a word. */
    const val KEEP_LOADED = 120.0
    /** No manifest, a failed download, or a look at whether the voice was switched off: not again before this long (s). */
    const val RETRY_AFTER = 6 * 3_600.0

    // The files of a pack.
    const val DURATION = "duration.onnx"
    const val TEXT = "text.onnx"
    const val VECTOR = "vector.onnx"
    const val VOCODER = "vocoder.onnx"
    const val VOICE = "voice.bin"
    const val LETTERS = "letters.bin"
    /** Whoever gets the voice gets its licence (Open RAIL-M). */
    const val LICENSE = "LICENSE.txt"
    private val needed = setOf(DURATION, TEXT, VECTOR, VOCODER, VOICE, LETTERS, LICENSE)

    enum class Wait { PHONE_TOO_SMALL, HEAR_PISTIO_FIRST, WIFI, BATTERY }

    /** What the download still waits for; null: go. [battery] in percent, null when the phone doesn't say. */
    fun waitsFor(memory: Long, heardPistio: Boolean, wifi: Boolean, battery: Int?): Wait? = when {
        memory < MIN_MEMORY -> Wait.PHONE_TOO_SMALL
        !heardPistio -> Wait.HEAR_PISTIO_FIRST
        !wifi -> Wait.WIFI
        battery == null || battery <= BATTERY_ABOVE -> Wait.BATTERY
        else -> null
    }

    private val json = Json { ignoreUnknownKeys = true }

    /** `{"off": true}` in place of the manifest: phones that already have the voice drop it and use their own again. */
    fun off(text: String): Boolean =
        runCatching { json.parseToJsonElement(text).jsonObject["off"]?.jsonPrimitive?.booleanOrNull }.getOrNull() == true

    /** Null when it's no voice for this phone: unreadable, incomplete, not over https, or not for this build yet. */
    fun pack(text: String, testBuild: Boolean): VoicePack? =
        runCatching { json.decodeFromString(VoicePack.serializer(), text) }.getOrNull()?.takeIf { p ->
            (p.everyone || testBuild) && p.files.map { it.name }.toSet() == needed && p.files.size == needed.size &&
                p.files.all { it.url.startsWith("https://") && it.bytes > 0 && it.sha256.length == 64 }
        }
}

/** The numbers of the voice (its tts.json): how its blocks of sound add up. */
object VoiceShape {
    const val SAMPLE_RATE = 44_100
    /** Samples in one block of the drawing: 512 x 6. */
    const val BLOCK = 3_072
    /** Numbers per block: 24 x 6. */
    const val CHANNELS = 144
    /** Rounds of drawing a sentence; more is slower and hardly better. */
    const val STEPS = 5
    const val SPEED = 1.05f
    /** voice.bin: this many floats for the sound, then [RHYTHM] for the rhythm, little-endian. */
    const val STYLE = 50 * 256
    const val RHYTHM = 8 * 16

    fun blocks(seconds: Float): Int = ((seconds * SAMPLE_RATE).toInt() + BLOCK - 1).coerceAtLeast(BLOCK) / BLOCK

    /** Which noise a sentence is drawn from. Always the same one, so a sentence that sounds right once always does.
     * Of 1 to 8, the one Apple's recogniser understood best (ten sentences, 2026-12-24); 8 steps were no better. */
    const val SEED = 2

    /** [n] normally distributed numbers (Box and Muller), the same on every phone. */
    fun noise(n: Int): FloatArray {
        val random = Random(SEED)
        val out = FloatArray(n)
        for (i in 0 until n step 2) {
            val r = sqrt(-2 * ln(1 - random.nextDouble()))
            val a = 2 * PI * random.nextDouble()
            out[i] = (r * cos(a)).toFloat()
            if (i + 1 < n) out[i + 1] = (r * sin(a)).toFloat()
        }
        return out
    }

    /** Samples in one of the short pieces (10 ms) [cut] looks at. */
    const val PIECE = 441

    /**
     * The model leaves up to 0.6 s of silence before the words and speaks quietly. [peaks] is the loudest sample of
     * each [PIECE]; the answer says which pieces to keep and how much louder to make them. Null when nothing is heard.
     */
    fun cut(peaks: FloatArray): VoiceCut? {
        val loudest = peaks.maxOrNull() ?: return null
        if (loudest < 0.01f) return null
        val heard = loudest * 0.02f
        return VoiceCut(
            from = (peaks.indexOfFirst { it > heard } - 4).coerceAtLeast(0),
            until = (peaks.indexOfLast { it > heard } + 11).coerceAtMost(peaks.size),
            gain = (0.85f / loudest).coerceIn(1f, 4f),
        )
    }
}

/** Pieces [from] until [until] of a sentence, [gain] times louder. */
data class VoiceCut(val from: Int, val until: Int, val gain: Float)
