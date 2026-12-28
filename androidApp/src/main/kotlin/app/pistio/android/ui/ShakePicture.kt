package app.pistio.android.ui

import androidx.compose.animation.core.withInfiniteAnimationFrameNanos
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.unit.Dp
import app.pistio.core.social.ArtLayer
import app.pistio.core.social.ArtShape
import app.pistio.core.social.ArtStep
import app.pistio.core.social.ShakeArt
import app.pistio.core.social.ShakeMoment

/**
 * Two people shaking their phones (ShakeArt, shared with the iPhone). As high as its place, without [top], the strip
 * under the clock: only sky goes there. [still]: no motion, for who switched animations off.
 */
@Composable
fun ShakePicture(moment: ShakeMoment, still: Boolean, top: Dp, modifier: Modifier = Modifier) {
    var seconds by remember(moment) { mutableDoubleStateOf(0.0) }
    LaunchedEffect(moment, still) {
        if (still) return@LaunchedEffect
        var began = 0L
        while (ShakeArt.moves(moment, seconds)) withInfiniteAnimationFrameNanos { now ->
            if (began == 0L) began = now
            val t = (now - began) / 1e9
            // 30 pictures a second are enough, also on a 120 Hz screen.
            if (t - seconds > 0.9 / ShakeArt.FRAMES_PER_SECOND || !ShakeArt.moves(moment, t)) seconds = t
        }
    }
    val drawn = remember { HashMap<Int, DrawnLayer>() }
    Canvas(modifier.clipToBounds()) {
        val clock = top.toPx()
        val scale = (size.height - clock) / ShakeArt.HEIGHT.toFloat()
        withTransform({
            translate((size.width - ShakeArt.WIDTH.toFloat() * scale) / 2, clock)
            scale(scale, scale, Offset.Zero)
        }) {
            for (p in ShakeArt.pieces(moment, seconds, still)) {
                val layer = drawn.getOrPut(p.layer.id) { DrawnLayer(p.layer) }
                val place = Matrix().apply {
                    this[0, 0] = p.a.toFloat(); this[0, 1] = p.b.toFloat()
                    this[1, 0] = p.c.toFloat(); this[1, 1] = p.d.toFloat()
                    this[3, 0] = p.tx.toFloat(); this[3, 1] = p.ty.toFloat()
                }
                withTransform({ transform(place); layer.clip?.let { clipPath(it) } }) {
                    for (s in layer.shapes) {
                        s.fill?.let { drawPath(s.path, it, alpha = p.alpha.toFloat()) }
                        s.stroke?.let { drawPath(s.path, s.line, alpha = p.alpha.toFloat(), style = it) }
                    }
                }
            }
        }
    }
}

/** A layer's outlines, prepared once. */
private class DrawnLayer(layer: ArtLayer) {
    val clip = layer.clip?.let(::path)
    val shapes = layer.shapes.map(::DrawnShape)
}

private class DrawnShape(s: ArtShape) {
    val path = path(s.steps)
    val fill: Brush? = when {
        s.fill == 0L -> null
        s.fillEnd == 0L -> SolidColor(Color(s.fill))
        else -> Brush.verticalGradient(listOf(Color(s.fill), Color(s.fillEnd)), startY = s.top.toFloat(), endY = s.bottom.toFloat())
    }
    val line = Color(s.line)
    val stroke = if (s.line == 0L) null else Stroke(s.width.toFloat(), cap = StrokeCap.Round, join = StrokeJoin.Round)
}

private fun path(steps: List<ArtStep>) = Path().apply {
    for (s in steps) when (s.kind) {
        ArtStep.MOVE -> moveTo(s.x.toFloat(), s.y.toFloat())
        ArtStep.LINE -> lineTo(s.x.toFloat(), s.y.toFloat())
        ArtStep.CURVE -> cubicTo(s.x1.toFloat(), s.y1.toFloat(), s.x2.toFloat(), s.y2.toFloat(), s.x.toFloat(), s.y.toFloat())
        else -> close()
    }
}
