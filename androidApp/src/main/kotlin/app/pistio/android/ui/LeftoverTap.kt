package app.pistio.android.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import kotlinx.coroutines.delay

/**
 * A double tap on the last button of the first questions must not press what appears under it: "Done" twice opened Explore
 * before anyone saw "Turn on location". With [on], touches are ignored for the first half second on screen.
 */
@Composable
internal fun Modifier.ignoreLeftoverTap(on: Boolean): Modifier {
    var waiting by remember { mutableStateOf(on) }
    LaunchedEffect(Unit) { delay(500); waiting = false }
    return if (!waiting) this else pointerInput(Unit) {
        awaitPointerEventScope { while (true) awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() } }
    }
}
