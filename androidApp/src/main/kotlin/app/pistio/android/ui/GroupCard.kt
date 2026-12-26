package app.pistio.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.pistio.android.Usage
import app.pistio.core.group.MemberStatus
import app.pistio.core.i18n.Speech
import app.pistio.core.group.RegroupStatus
import app.pistio.core.group.RegroupSummary

/** "Waiting for the group": who's here, who's coming and when, and anyone who needs checking on. */
@Composable
fun GroupCard(summary: RegroupSummary, speech: Speech, onStop: () -> Unit, onMeetElsewhere: (() -> Unit)?) {
    val sp = speech
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.96f))) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.Groups, null, tint = Look.link)
                Column(Modifier.weight(1f).padding(start = 10.dp)) {
                    Text(headline(summary, sp), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text(sp.texts.waitingAt + summary.meetingName, style = MaterialTheme.typography.bodySmall)
                }
                IconButton(onClick = { Usage.tap("wait_for_group_stop"); onStop() }) { Icon(Icons.Filled.Close, sp.texts.stopWaiting) }
            }
            summary.members.sortedBy { order(it.status) }.forEach { MemberRow(it, sp) }
            summary.alternative?.let { alt ->
                if (onMeetElsewhere != null) {
                    OutlinedButton(onClick = { Usage.tap("meet_elsewhere"); onMeetElsewhere() }, modifier = Modifier.fillMaxWidth()) {
                        Text(sp.texts.meetAtInsteadEveryoneIn(meetingName = alt.meetingName, minutes = sp.minutes(alt.latestArrival)))
                    }
                }
            }
        }
    }
}

@Composable
private fun MemberRow(m: MemberStatus, sp: Speech) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(10.dp).background(color(m), CircleShape))
        Text(m.name, Modifier.padding(start = 10.dp).weight(0.35f), fontWeight = FontWeight.Medium)
        Text(detail(m, sp), Modifier.weight(0.65f), style = MaterialTheme.typography.bodyMedium,
            color = if (m.concern) Look.pair(Color(0xFFC62828), Color(0xFFFF8A73)) else MaterialTheme.colorScheme.onSurface)
    }
}

private fun headline(s: RegroupSummary, sp: Speech): String = when {
    s.everyoneHere -> sp.texts.everyonesHereTitle
    s.allTogetherIn != null -> sp.texts.allTogetherIn + (if (s.togetherIsMinimum) "≥ " else "~") + sp.minutes(s.allTogetherIn)
    else -> sp.texts.ofHere(members = s.members.count { it.status == RegroupStatus.HERE }, count = s.members.size)
}

/** One line per friend, Life360-style: status, place, and how fresh the position is. */
private fun detail(m: MemberStatus, sp: Speech): String {
    val where = m.whereShort?.let { " · $it" } ?: ""
    val battery = m.battery?.takeIf { it <= 20 }?.let { " · 🔋$it%" } ?: ""
    return when (m.status) {
        RegroupStatus.HERE -> sp.texts.hereTitle
        RegroupStatus.COMING -> sp.texts.awayWithMinutes(sp.minutes(m.eta)) + where
        RegroupStatus.OFF_COURSE -> sp.texts.tookAnotherWay + sp.minutes(m.eta) + where
        RegroupStatus.STOPPED -> sp.texts.stoppedPart + sp.minutes(m.idleFor) + where
        RegroupStatus.LAST_SEEN -> sp.texts.lastSeenAgo(sp.minutes(m.idleFor)) + where + battery
        RegroupStatus.PAUSED -> sp.texts.locationPaused
        RegroupStatus.CANT_REACH -> sp.texts.cantGetHereTitle + where
    }
}

private fun color(m: MemberStatus): Color = when {
    m.concern -> Color(0xFFC62828)
    m.status == RegroupStatus.HERE -> Color(0xFF2E7D32)
    m.status == RegroupStatus.COMING -> Brand.Teal
    m.status == RegroupStatus.LAST_SEEN || m.status == RegroupStatus.PAUSED -> Color.Gray
    else -> Color(0xFFEF6C00)
}

private fun order(s: RegroupStatus) = when (s) {
    RegroupStatus.CANT_REACH, RegroupStatus.STOPPED, RegroupStatus.LAST_SEEN -> 0
    RegroupStatus.OFF_COURSE -> 1
    RegroupStatus.COMING -> 2
    RegroupStatus.PAUSED -> 3
    RegroupStatus.HERE -> 4
}
