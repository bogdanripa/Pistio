package app.pistio.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.DirectionsWalk
import androidx.compose.material.icons.filled.DownhillSkiing
import androidx.compose.material.icons.filled.PauseCircle
import androidx.compose.material.icons.filled.Snowboarding
import androidx.compose.material.icons.filled.Stairs
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.pistio.core.activity.ActivityKind
import app.pistio.core.activity.SkiDayStats
import app.pistio.core.map.MapWay
import app.pistio.core.map.PisteDifficulty
import app.pistio.core.map.WayType
import app.pistio.core.routing.Route
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlin.math.roundToInt

/** Pistio brand colours (docs/brand). */
object Brand {
    val Blue = Color(0xFF0045FB)
    val Teal = Color(0xFF00D8CC)
    val Navy = Color(0xFF051840)
}

@Composable
fun PistioTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = lightColorScheme(primary = Brand.Blue, secondary = Brand.Navy, tertiary = Brand.Teal),
        content = content,
    )
}

object Format {
    fun distance(m: Double) = if (m >= 1000) "%.1f km".format(m / 1000) else "${m.roundToInt()} m"
    fun speed(mps: Double) = "${(mps * 3.6).roundToInt()} km/h"
    /** Elapsed time as a stopwatch: 0:42, 1:05:09. */
    fun clock(seconds: Double): String {
        val t = seconds.coerceAtLeast(0.0).toLong()
        val h = t / 3600; val m = (t % 3600) / 60; val s = t % 60
        return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
    }
    fun altitude(m: Double?) = m?.let { "${it.roundToInt()} m" } ?: "–"
    fun duration(s: Double): String {
        if (!s.isFinite()) return "–"
        val mins = (s / 60).roundToInt()
        return if (mins >= 60) "${mins / 60} h ${mins % 60} min" else "${maxOf(mins, 1)} min"
    }
    private val zone get() = ZoneId.systemDefault()
    fun day(epoch: Double): String = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)
        .format(Instant.ofEpochMilli((epoch * 1000).toLong()).atZone(zone))
    fun time(epoch: Double): String = DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT)
        .format(Instant.ofEpochMilli((epoch * 1000).toLong()).atZone(zone))
}

val PisteDifficulty?.color: Color
    get() = when (this) {
        PisteDifficulty.NOVICE -> Color(0xFF2E7D32)
        PisteDifficulty.EASY -> Color(0xFF1565C0)
        PisteDifficulty.INTERMEDIATE -> Color(0xFFD32F2F)
        PisteDifficulty.ADVANCED, PisteDifficulty.EXPERT -> Color(0xFF111111)
        PisteDifficulty.FREERIDE -> Color(0xFFEF6C00)
        null -> Color(0xFF7B1FA2)
    }

val MapWay.color: Color get() = if (type == WayType.PISTE) difficulty.color else Color(0xFF616161)

val MapWay.icon: ImageVector
    get() = when (type) {
        WayType.LIFT -> Icons.Filled.Stairs
        WayType.PISTE -> Icons.Filled.DownhillSkiing
        WayType.CONNECTOR -> Icons.AutoMirrored.Filled.DirectionsWalk
    }

val ActivityKind.label get() = when (this) { ActivityKind.SKIING -> "Skiing"; ActivityKind.LIFT -> "On a lift"; ActivityKind.STOPPED -> "Stopped" }
val ActivityKind.color get() = when (this) { ActivityKind.SKIING -> Color(0xFF1565C0); ActivityKind.LIFT -> Color(0xFFEF6C00); ActivityKind.STOPPED -> Color.Gray }
val ActivityKind.icon get() = when (this) {
    ActivityKind.SKIING -> Icons.Filled.Snowboarding; ActivityKind.LIFT -> Icons.Filled.Stairs; ActivityKind.STOPPED -> Icons.Filled.PauseCircle
}

@Composable
fun WayRow(way: MapWay, modifier: Modifier = Modifier) {
    Row(modifier.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(32.dp).background(way.color, RoundedCornerShape(7.dp)), contentAlignment = Alignment.Center) {
            Icon(way.icon, null, tint = Color.White, modifier = Modifier.size(20.dp))
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(way.displayName)
            Text("${way.kindLabel} · ${Format.distance(way.length)}", style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (way.status == app.pistio.core.map.OperatingStatus.CLOSED) {
            Text("Closed", color = Color(0xFFD32F2F), fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelSmall)
        }
    }
}

@Composable
fun StatTile(title: String, value: String, modifier: Modifier = Modifier) {
    Column(modifier) {
        Text(value, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        Text(title, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
fun StatsGrid(stats: SkiDayStats) {
    val rows = listOf(
        listOf("Downhill" to Format.distance(stats.downhillDistance), "Vertical" to Format.distance(stats.verticalDescent),
            "Top speed" to Format.speed(stats.topSpeed)),
        listOf("Runs" to "${stats.runs}", "Lifts" to "${stats.liftRides}", "Avg speed" to Format.speed(stats.averageSpeed)),
        listOf("Skiing" to Format.duration(stats.skiingTime), "Breaks" to Format.duration(stats.breakTime),
            "Max altitude" to Format.altitude(stats.maxAltitude)),
    )
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        rows.forEach { row ->
            Row(Modifier.fillMaxWidth()) { row.forEach { (t, v) -> StatTile(t, v, Modifier.weight(1f)) } }
        }
    }
}

@Composable
fun RouteSteps(route: Route) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        route.steps.forEachIndexed { i, step ->
            Row(verticalAlignment = Alignment.Top) {
                Box(Modifier.size(24.dp).background(MaterialTheme.colorScheme.surfaceVariant, CircleShape), contentAlignment = Alignment.Center) {
                    Text("${i + 1}", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                }
                Spacer(Modifier.width(12.dp))
                Column {
                    Text(step.instruction)
                    Text("${Format.distance(step.distance)} · ${Format.duration(step.duration)}",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(text, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary,
        modifier = modifier.padding(top = 16.dp, bottom = 6.dp))
}
