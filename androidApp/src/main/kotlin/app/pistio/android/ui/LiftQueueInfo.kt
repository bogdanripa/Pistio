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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.pistio.android.AppViewModel
import app.pistio.core.activity.QueueLevel
import app.pistio.core.community.QueueTimes
import app.pistio.core.i18n.Speech
import app.pistio.core.map.MapWay
import app.pistio.core.routing.LiftWaitInfo
import app.pistio.core.routing.WaitSource

/** What [LiftQueueInfo] shows for [way]; empty when nothing was ever measured there. */
@Composable
internal fun liftWaitInfo(vm: AppViewModel, way: MapWay, sp: Speech): LiftWaitInfo {
    val rec by vm.tracker.state.collectAsStateWithLifecycle()
    val today by vm.container.todayQueues.collectAsStateWithLifecycle()
    val all by vm.contributions.all.collectAsStateWithLifecycle()
    return remember(way.id, rec.isRecording, today, all) {
        LiftWaitInfo.of(way, vm.navigator.profile(), vm.conditions(), if (rec.isRecording) today else null, sp)
    }
}

/**
 * The live map's lift sheet: the wait the router counts on at [way] (live, usual for this half hour, or your
 * own usual there) and, while a day is recording, your measured rides on it today. Nothing for a slope, or
 * when nothing was ever measured there. A live wait is left out when the sheet already shows "Queue now".
 */
@Composable
fun LiftQueueInfo(vm: AppViewModel, way: MapWay, sp: Speech, modifier: Modifier = Modifier) {
    if (!way.isLift) return
    val all by vm.contributions.all.collectAsStateWithLifecycle()
    val info = liftWaitInfo(vm, way, sp)
    if (info.isEmpty) return
    val queueNow = remember(all, way.id) { QueueTimes.estimate(all, way.id, app.pistio.core.Time.now()) != null }
    LiftWaitRows(info, sp.texts.yourRidesToday, modifier,
        showExpected = !(queueNow && info.source == WaitSource.LIVE.key))
}

/**
 * A lift's queue, compactly: the wait to expect (a dot coloured by how bad), then your rides on it with their
 * measured waits ("10:42 · 3 min wait"), the one boarded at [highlightAt] in bold.
 */
@Composable
fun LiftWaitRows(info: LiftWaitInfo, title: String, modifier: Modifier = Modifier, showExpected: Boolean = true, highlightAt: Double? = null) {
    Column(modifier.fillMaxWidth().testTag("liftWaits"), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (showExpected) info.expected?.let { e ->
            Row(Modifier.testTag("liftWaitExpected"), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(10.dp).background((info.expectedLevel ?: QueueLevel.NONE).color, CircleShape))
                Spacer(Modifier.width(8.dp))
                Text(e, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            }
        }
        if (info.rides.isNotEmpty()) {
            Text(title.uppercase(), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, letterSpacing = 0.8.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 2.dp))
            info.rides.forEach { r ->
                Row(Modifier.testTag("liftRideWait"), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(8.dp).background(r.level.color, CircleShape))
                    Spacer(Modifier.width(8.dp))
                    Text(r.line, style = MaterialTheme.typography.bodyMedium,
                        fontWeight = if (highlightAt == r.boardedAt) FontWeight.Bold else FontWeight.Normal)
                }
            }
        }
    }
}
