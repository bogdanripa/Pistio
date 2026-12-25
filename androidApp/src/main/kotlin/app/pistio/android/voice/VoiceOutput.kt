package app.pistio.android.voice

import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import app.pistio.core.i18n.Lang
import app.pistio.core.voice.PhoneVoice
import app.pistio.core.voice.PhoneVoices
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.io.File
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger

/**
 * Speaks guidance like a car navigator: tagged as navigation guidance so it goes to the headset or
 * the phone speaker and briefly ducks music instead of stopping it. A newer instruction replaces one
 * still being spoken.
 */
class VoiceOutput(private val context: Context, private val scope: CoroutineScope) : TextToSpeech.OnInitListener {
    private var tts: TextToSpeech? = null
    private var ready = false
    private val pending = ArrayDeque<Pair<String, (() -> Unit)?>>()
    private val callbacks = HashMap<String, () -> Unit>()
    private val ids = AtomicInteger()
    private val main = Handler(Looper.getMainLooper())
    private val audio = context.getSystemService(AudioManager::class.java)
    private val attributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
        .setAudioAttributes(attributes)
        .build()

    val own = OwnVoice(context.applicationContext, scope)
    /** Pistio's own voice saying or making a sentence, and what to do after it. */
    private var making: Job? = null
    private var player: MediaPlayer? = null
    private var afterOwn: (() -> Unit)? = null

    /** Speaks [text]; [then] runs when it has finished (or failed). */
    fun speak(text: String, then: (() -> Unit)? = null) {
        if (text.isBlank()) { then?.invoke(); return }
        if (Looper.myLooper() != Looper.getMainLooper()) { main.post { speak(text, then) }; return }
        dropOwn()
        if (!own.ready.value) { sayWithPhone(text, then); return }
        tts?.stop()
        afterOwn = then
        making = scope.launch(Dispatchers.Main) {
            val sound = own.sound(text, languageTag)
            if (sound != null && play(sound)) return@launch
            afterOwn = null
            sayWithPhone(text, then)
        }
    }

    private fun play(sound: File): Boolean = runCatching {
        audio.requestAudioFocus(focus)
        player = MediaPlayer().apply {
            setAudioAttributes(attributes)
            setDataSource(sound.path)
            setOnCompletionListener { ownFinished(it) }
            setOnErrorListener { p, _, _ -> ownFinished(p); true }
            prepare()
            start()
        }
    }.onFailure { player?.release(); player = null }.isSuccess

    private fun ownFinished(p: MediaPlayer) {
        if (p !== player) return
        val then = afterOwn
        afterOwn = null
        dropOwn()
        audio.abandonAudioFocusRequest(focus)
        own.spoke()
        then?.invoke()
    }

    /** A newer sentence, or silence: the one being made or said goes, but what waits for its end still runs. */
    private fun dropOwn() {
        making?.cancel()
        making = null
        player?.release()
        player = null
        afterOwn?.let { afterOwn = null; it() }
    }

    private fun sayWithPhone(text: String, then: (() -> Unit)?) {
        val engine = tts ?: TextToSpeech(context.applicationContext, this).also { tts = it }
        if (!ready) { pending += text to then; return }
        if (voicesMayHaveChanged) applyLanguage(engine)
        val id = "u${ids.incrementAndGet()}"
        then?.let { callbacks[id] = it }
        audio.requestAudioFocus(focus)
        engine.speak(text, TextToSpeech.QUEUE_FLUSH, Bundle(), id)
    }

    /** Language guidance is spoken in ("en", "ro", "ro-RO"). */
    var languageTag: String = Locale.getDefault().toLanguageTag()
        set(value) {
            if (field == value) return
            field = value
            tts?.let { if (ready) applyLanguage(it) }
        }

    /** The best voice on the phone for the language; among equals, the one picked in the phone's settings. */
    private fun applyLanguage(engine: TextToSpeech) {
        val lang = Lang.fromTag(languageTag)
        val locale = when (lang) {
            Lang.EN -> Locale.getDefault().takeIf { it.language == "en" } ?: Locale.US
            // French as a Swiss or Canadian phone says it, when the phone is in the same language.
            else -> Locale.getDefault().takeIf { it.language == lang.tag } ?: Locale.forLanguageTag(lang.locale)
        }
        if (engine.setLanguage(locale) < TextToSpeech.LANG_AVAILABLE) {
            // No voice installed for it: the phrases are still in that language, read by the default voice.
            if (lang == Lang.EN) engine.setLanguage(Locale.US)
        }
        // Some speech engines fail instead of answering here; the language set above still speaks.
        runCatching {
            val current = engine.voice?.name
            val installed = engine.voices.orEmpty().filter { TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in it.features.orEmpty() }
            val best = PhoneVoices.best(
                installed.map { PhoneVoice(it.name, it.locale.toLanguageTag(), it.quality, !it.isNetworkConnectionRequired, it.name == current) },
                lang, Locale.getDefault().country,
            )
            if (best != null && best.id != current) engine.voice = installed.first { it.name == best.id }
        }
        voicesMayHaveChanged = false
    }

    private var voicesMayHaveChanged = false

    /** The phone's own voices: pick one, or download a better one. The next sentence uses it. */
    fun openPhoneVoices(from: Context) {
        voicesMayHaveChanged = true
        runCatching { from.startActivity(Intent("com.android.settings.TTS_SETTINGS")) }
            .recoverCatching { from.startActivity(Intent(TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA)) }
    }

    fun stop() {
        dropOwn()
        tts?.stop()
        audio.abandonAudioFocusRequest(focus)
    }

    override fun onInit(status: Int) {
        val engine = tts ?: return
        if (status != TextToSpeech.SUCCESS) {
            pending.forEach { it.second?.invoke() }
            pending.clear()
            return
        }
        engine.setAudioAttributes(attributes)
        applyLanguage(engine)
        engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {}
            override fun onDone(utteranceId: String?) { main.post { own.spoke() }; finished(utteranceId) }
            @Deprecated("Required override") override fun onError(utteranceId: String?) = finished(utteranceId)
            override fun onStop(utteranceId: String?, interrupted: Boolean) = finished(utteranceId)
        })
        ready = true
        val queued = pending.toList()
        pending.clear()
        queued.forEach { (text, then) -> sayWithPhone(text, then) }
    }

    private fun finished(id: String?) {
        main.post {
            if (tts?.isSpeaking != true) audio.abandonAudioFocusRequest(focus)
            id?.let { callbacks.remove(it) }?.invoke()
        }
    }

    fun shutdown() {
        dropOwn()
        tts?.shutdown()
        tts = null
        ready = false
    }
}
