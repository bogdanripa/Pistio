package app.pistio.android.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp

/**
 * One size for all the tab bar's labels: it grows with the phone's text up to 1.3, as far as the longest label has room.
 * Material leaves 8 dp between the tabs and 4 dp on both sides of each label.
 */
@Composable
internal fun tabLabelSize(labels: List<String>, style: TextStyle, barWidthDp: Int): TextUnit {
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    return remember(labels, style, density, barWidthDp) {
        // Counted in pixels: from Android 14 on, sp don't grow in a straight line, so a share of an sp size isn't that share on screen.
        val room = with(density) { ((barWidthDp - 8 * (labels.size - 1)) / labels.size.toFloat() - 8 - 1).dp.toPx() }
        val size = with(density) { style.fontSize.toPx() }
        val largest = with(Density(density.density, 1f)) { style.fontSize.toPx() } * 1.3f
        val widest = labels.maxOf { measurer.measure(it, style, softWrap = false).size.width }
        with(density) { minOf(size, largest, size * room / widest).toSp() }
    }
}
