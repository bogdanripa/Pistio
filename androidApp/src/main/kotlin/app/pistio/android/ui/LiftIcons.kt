package app.pistio.android.ui

import app.pistio.android.data.texts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.pistio.core.map.LiftKind
import app.pistio.core.map.LiftType
import app.pistio.core.map.PisteMapStyle

/** The shared lift icons ([app.pistio.core.map.LiftIcons]) as Compose vectors, built once each. */
private val vectors: Map<LiftKind, ImageVector> = LiftKind.entries.associateWith { k ->
    ImageVector.Builder(name = "lift_${k.name.lowercase()}", defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f)
        .addPath(addPathNodes(k.iconPath), fill = SolidColor(Color.Black))
        .build()
}

val LiftKind.imageVector: ImageVector get() = vectors.getValue(this)

/** The same outline as an Android [android.graphics.Path] in its 24×24 box, for drawing on the map canvas. */
private val canvasPaths: Map<LiftKind, android.graphics.Path> = LiftKind.entries.associateWith { k ->
    PathParser().parsePathString(k.iconPath).toPath().asAndroidPath()
}

/** The skis of a ski rental on the map, in the same box. */
internal val skisPath: android.graphics.Path = PathParser().parsePathString(app.pistio.core.map.LiftIcons.SKIS).toPath().asAndroidPath()

fun LiftKind.canvasPath(): android.graphics.Path = canvasPaths.getValue(this)

/** A human name for the kind, for screen readers. */
val LiftKind.spokenName: String get() = when (this) {
    LiftKind.GONDOLA -> texts.gondola
    LiftKind.CHAIR -> texts.chairlift
    LiftKind.CABLE_CAR -> texts.cableCar
    LiftKind.DRAG -> texts.dragLift
    LiftKind.GENERIC -> texts.lift
}

/**
 * A lift's icon on the lift tile: white glyph on the near-black lift colour, with a light rim so the tile
 * still has an edge on a dark surface.
 */
@Composable
fun LiftTile(kind: LiftKind, size: Dp = 32.dp, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(size / 4)
    Box(
        modifier.size(size).background(Color(PisteMapStyle.LIFT.toInt()), shape).border(1.dp, Color.White.copy(alpha = 0.35f), shape),
        contentAlignment = Alignment.Center,
    ) {
        Icon(kind.imageVector, kind.spokenName, tint = Color.White, modifier = Modifier.size(size * 0.7f))
    }
}

@Composable
fun LiftTile(type: LiftType?, size: Dp = 32.dp, modifier: Modifier = Modifier) = LiftTile(LiftKind.of(type), size, modifier)
