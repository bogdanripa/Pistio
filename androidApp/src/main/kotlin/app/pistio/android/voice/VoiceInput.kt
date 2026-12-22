package app.pistio.android.voice

import app.pistio.android.data.tr
import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale

/**
 * Speech recognition for short requests ("let's go to slope 32"). Prefers on-device recognition,
 * because there's often no reception on the mountain, and uses a Bluetooth headset's microphone
 * when one is connected. Call from the main thread.
 */
class VoiceInput(private val context: Context) {
    /** Language to recognise ("ro", "en-GB"); the phone's by default. */
    var languageTag: () -> String = { Locale.getDefault().toLanguageTag() }

    private var recognizer: SpeechRecognizer? = null
    private val audio = context.getSystemService(AudioManager::class.java)
    private val _listening = MutableStateFlow(false)
    val listening: StateFlow<Boolean> = _listening.asStateFlow()
    private val _heard = MutableStateFlow<String?>(null)
    /** Partial and final text, for showing what was understood. */
    val heard: StateFlow<String?> = _heard.asStateFlow()

    val isAvailable: Boolean get() = SpeechRecognizer.isRecognitionAvailable(context)
    val hasPermission: Boolean
        get() = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    fun listen(onResult: (String) -> Unit, onError: (String) -> Unit, preferOffline: Boolean = true) {
        if (!hasPermission) { onError(tr("Allow microphone access to use voice commands.", "Dă-i voie la microfon ca să vorbești cu Pistio.")); return }
        if (!isAvailable) { onError(tr("Speech recognition isn't available on this phone.", "Telefonul ăsta nu are recunoaștere vocală.")); return }
        cancel()
        useHeadsetMic(true)
        val r = SpeechRecognizer.createSpeechRecognizer(context)
        recognizer = r
        _listening.value = true
        _heard.value = null
        r.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {}
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {}
            override fun onEvent(eventType: Int, params: Bundle?) {}
            override fun onPartialResults(partialResults: Bundle?) {
                partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.let { _heard.value = it }
            }
            override fun onResults(results: Bundle?) {
                val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                done()
                if (text.isNullOrBlank()) onError(tr("Sorry, I didn't catch that.", "N-am prins. Mai zi o dată.")) else { _heard.value = text; onResult(text) }
            }
            override fun onError(error: Int) {
                done()
                val offlineMissing = error == SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED ||
                    error == SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE || error == SpeechRecognizer.ERROR_SERVER
                if (preferOffline && offlineMissing) { listen(onResult, onError, preferOffline = false); return }
                onError(when (error) {
                    SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> tr("Sorry, I didn't catch that.", "N-am prins. Mai zi o dată.")
                    SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> tr("No reception for voice recognition here.", "Aici n-ai semnal pentru recunoașterea vocală.")
                    SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> tr("Allow microphone access to use voice commands.", "Dă-i voie la microfon ca să vorbești cu Pistio.")
                    else -> tr("Voice recognition failed.", "Recunoașterea vocală n-a mers.")
                })
            }
        })
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, languageTag())
            .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
            .putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, preferOffline)
        r.startListening(intent)
    }

    fun cancel() {
        recognizer?.cancel()
        recognizer?.destroy()
        recognizer = null
        if (_listening.value) done()
    }

    private fun done() {
        _listening.value = false
        useHeadsetMic(false)
        val r = recognizer
        recognizer = null
        r?.destroy()
    }

    /** Routes the microphone to a connected Bluetooth headset (Android 12+). */
    private fun useHeadsetMic(on: Boolean) {
        if (Build.VERSION.SDK_INT < 31) return
        runCatching {
            if (on) {
                audio.availableCommunicationDevices.firstOrNull { it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO || it.type == AudioDeviceInfo.TYPE_BLE_HEADSET }
                    ?.let { audio.setCommunicationDevice(it) }
            } else {
                audio.clearCommunicationDevice()
            }
        }
    }
}
