package app.pistio.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AcUnit
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.HourglassBottom
import androidx.compose.material.icons.filled.PersonalInjury
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.pistio.android.AppViewModel
import app.pistio.core.Time
import app.pistio.core.activity.QueueLevel
import app.pistio.core.community.ContributionKind
import app.pistio.core.community.LiveReportStyle
import app.pistio.core.community.LiveReports
import app.pistio.core.i18n.Speech

val ContributionKind.reportIcon: ImageVector
    get() = when (this) {
        ContributionKind.CROWDING -> Icons.Filled.Groups
        ContributionKind.LONG_QUEUE -> Icons.Filled.HourglassBottom
        ContributionKind.ACCIDENT -> Icons.Filled.PersonalInjury
        ContributionKind.ICY -> Icons.Filled.AcUnit
        ContributionKind.CLOSURE -> Icons.Filled.Block
        ContributionKind.FOG -> Icons.Filled.Cloud
        ContributionKind.GREAT_SNOW -> Icons.Filled.AutoAwesome
        ContributionKind.QUEUE_TIME -> Icons.Filled.Timer
        else -> Icons.Filled.Warning
    }

val ContributionKind.reportColor: Color get() = Color(LiveReportStyle.color(this))
val ContributionKind.onReportColor: Color get() = Color(LiveReportStyle.onColor(this))
val QueueLevel.color: Color get() = Color(LiveReportStyle.queueColor(this))

/**
 * Waze for the mountain: big tiles you can hit with gloves on, one tap sends. The report is pinned to the
 * lift or slope you're on (or just the spot) and expires by itself. Below: what others reported nearby, with
 * "still there" / "gone" so stale reports die quickly.
 */
@Composable
fun LiveReportSheet(vm: AppViewModel, sp: Speech, onDone: () -> Unit) {
    val rec by vm.tracker.state.collectAsStateWithLifecycle()
    val all by vm.contributions.all.collectAsStateWithLifecycle()
    val map = vm.map
    val here = rec.lastPoint?.coordinate
    val pinned = remember(map, here) { if (map != null && here != null) LiveReports.pin(map, here) else null }
    var sent by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(sent) { if (sent != null) { kotlinx.coroutines.delay(2_500); onDone() } }

    Column(Modifier.padding(horizontal = 20.dp).verticalScroll(rememberScrollState()).navigationBarsPadding(),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Column {
            Text(sp.t("Live report · one tap", "Raport live · o atingere").uppercase(), style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary, letterSpacing = 1.5.sp)
            Text(sp.t("What's happening?", "Ce se întâmplă?").uppercase(), style = MaterialTheme.typography.headlineMedium,
                color = MaterialTheme.colorScheme.onSurface)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.Place, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(4.dp))
                Text(when {
                    here == null -> sp.t("Waiting for GPS…", "Se caută GPS…")
                    pinned != null -> sp.t("On ", "Pe ") + sp.shortName(pinned)
                    else -> sp.t("At your spot", "Unde ești acum")
                }, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }

        val done = sent
        if (done != null) {
            Row(Modifier.fillMaxWidth().background(Brand.hero, RoundedCornerShape(22.dp)).padding(20.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.CheckCircle, null, Modifier.size(40.dp), tint = Brand.Teal)
                Spacer(Modifier.width(14.dp))
                Column {
                    Text(sp.t("Sent", "Trimis").uppercase(), style = MaterialTheme.typography.headlineSmall, color = Color.White)
                    Text(done, style = MaterialTheme.typography.bodyMedium, color = Color.White.copy(alpha = 0.85f))
                }
            }
        } else {
            ContributionKind.liveReports.chunked(2).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    row.forEach { k ->
                        ReportTile(k, sp, enabled = here != null && map != null, modifier = Modifier.weight(1f)) {
                            val (ok, way) = vm.report(k)
                            if (ok) {
                                val mins = (k.lifetime / 60).toInt()
                                sent = LiveReportStyle.title(k, sp) + (way?.let { " · " + sp.shortName(it) } ?: "") +
                                    sp.t(" · fades in $mins min unless others confirm", " · dispare în $mins min dacă nu confirmă alții")
                            }
                        }
                    }
                }
            }
        }

        val now = Time.now()
        val nearby = remember(all, here, map?.id) { LiveReports.nearby(all, map?.id, here, now).take(6) }
        if (nearby.isNotEmpty() && done == null) {
            SectionTitle(sp.t("Reported near you", "Raportat lângă tine"))
            nearby.forEach { c ->
                val way = c.wayId?.let { map?.ways?.get(it) }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(40.dp).background(c.kind.reportColor, CircleShape), contentAlignment = Alignment.Center) {
                        Icon(c.kind.reportIcon, null, Modifier.size(22.dp), tint = c.kind.onReportColor)
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(LiveReportStyle.title(c.kind, sp), style = MaterialTheme.typography.titleMedium)
                        Text(listOfNotNull(way?.let { sp.shortName(it) }, LiveReportStyle.age(now - c.createdAt, sp),
                            if (c.confirmations.size > 1) sp.t("${c.confirmations.size} skiers", "${c.confirmations.size} schiori") else null)
                            .joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    if (c.authorId != vm.userId) {
                        FilledTonalButton(onClick = { vm.contributions.confirm(c.id, vm.userId) }, Modifier.heightIn(min = 48.dp)) {
                            Text(sp.t("Still there", "Încă e"))
                        }
                        Spacer(Modifier.width(6.dp))
                    }
                    OutlinedButton(onClick = { vm.contributions.dispute(c.id, vm.userId) }, Modifier.heightIn(min = 48.dp)) {
                        Text(sp.t("Gone", "Nu mai e"))
                    }
                }
            }
        }
        Text(sp.t("Reports are shared with skiers here and expire on their own. Wrong map data? Use Report a problem.",
            "Rapoartele se văd de schiorii din zonă și expiră singure. Date greșite pe hartă? Folosește Raportează o problemă."),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun ReportTile(kind: ContributionKind, sp: Speech, enabled: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val bg = kind.reportColor.copy(alpha = if (enabled) 1f else 0.4f)
    val fg = kind.onReportColor
    Column(modifier.heightIn(min = 104.dp).background(bg, RoundedCornerShape(22.dp))
        .clickable(enabled = enabled, role = Role.Button, onClick = onClick).padding(14.dp),
        verticalArrangement = Arrangement.SpaceBetween) {
        Icon(kind.reportIcon, null, Modifier.size(32.dp), tint = fg)
        Spacer(Modifier.height(8.dp))
        Text(LiveReportStyle.title(kind, sp).uppercase(), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.ExtraBold,
            color = fg, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(LiveReportStyle.hint(kind, sp), style = MaterialTheme.typography.labelMedium, color = fg.copy(alpha = 0.9f),
            maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
