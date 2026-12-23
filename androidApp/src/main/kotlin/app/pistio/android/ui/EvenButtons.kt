package app.pistio.android.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Buttons that belong together: side by side, each as wide as its words and all as tall as the tallest; when the words
 * don't fit in one row, one under the other, all as wide as the space. No button ever wraps while there's room.
 */
@Composable
fun EvenButtons(modifier: Modifier = Modifier, gap: Dp = 10.dp, content: @Composable () -> Unit) = Layout(content, modifier) { items, limits ->
    val space = gap.roundToPx()
    val widths = items.map { it.maxIntrinsicWidth(Constraints.Infinity) }
    val gaps = space * (items.size - 1).coerceAtLeast(0)
    if (!limits.hasBoundedWidth || widths.sum() + gaps <= limits.maxWidth) {
        val height = items.indices.maxOfOrNull { items[it].maxIntrinsicHeight(widths[it]) } ?: 0
        val placed = items.mapIndexed { i, m -> m.measure(Constraints(minWidth = widths[i], maxWidth = widths[i], minHeight = height)) }
        layout((widths.sum() + gaps).coerceAtLeast(limits.minWidth), placed.maxOfOrNull { it.height } ?: 0) {
            var x = 0
            placed.forEach { it.placeRelative(x, 0); x += it.width + space }
        }
    } else {
        val placed = items.map { it.measure(Constraints(minWidth = limits.maxWidth, maxWidth = limits.maxWidth)) }
        layout(limits.maxWidth, placed.sumOf { it.height } + gaps) {
            var y = 0
            placed.forEach { it.placeRelative(0, y); y += it.height + space }
        }
    }
}
