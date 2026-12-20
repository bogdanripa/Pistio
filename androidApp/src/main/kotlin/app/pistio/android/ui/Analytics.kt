package app.pistio.android.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import app.pistio.android.Usage

/** Logs "ui screen" when this screen or sheet appears and "screen_close" (with its time on screen) when it goes. */
@Composable
fun TrackScreen(name: String, from: String? = null) {
    DisposableEffect(name) {
        Usage.opened(name, from)
        onDispose { Usage.closed(name) }
    }
}
