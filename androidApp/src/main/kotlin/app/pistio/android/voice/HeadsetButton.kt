package app.pistio.android.voice

import android.content.Context
import android.content.Intent
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.view.KeyEvent

/**
 * While navigating, a press on the headset's button (or an earbud tap mapped to play/pause) starts a
 * voice request, like Waze. If music is playing in another app, Android gives the button to that app.
 */
class HeadsetButton(context: Context, private val onPress: () -> Unit) {
    private val session = MediaSession(context, "Pistio").apply {
        setCallback(object : MediaSession.Callback() {
            override fun onMediaButtonEvent(intent: Intent): Boolean {
                @Suppress("DEPRECATION")
                val event = intent.getParcelableExtra<KeyEvent>(Intent.EXTRA_KEY_EVENT) ?: return false
                if (event.action != KeyEvent.ACTION_DOWN || event.repeatCount > 0) return true
                return when (event.keyCode) {
                    KeyEvent.KEYCODE_HEADSETHOOK, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
                    KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.KEYCODE_MEDIA_PAUSE -> { onPress(); true }
                    else -> false
                }
            }
        })
    }

    var active: Boolean = false
        set(value) {
            if (field == value) return
            field = value
            session.setPlaybackState(PlaybackState.Builder()
                .setActions(PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE)
                .setState(if (value) PlaybackState.STATE_PLAYING else PlaybackState.STATE_STOPPED, 0, 1f)
                .build())
            session.isActive = value
        }

    fun release() = session.release()
}
