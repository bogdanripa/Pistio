package app.pistio.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Navigation
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.pistio.android.AppViewModel
import app.pistio.android.Usage
import app.pistio.core.Time
import app.pistio.core.social.MeetUp
import app.pistio.core.social.MeetUpNow
import app.pistio.core.social.MeetUps

/** A friend set a meeting point: who, where, and one big button for my own way there. */
@Composable
internal fun MeetUpOfferCard(vm: AppViewModel, m: MeetUp) {
    val sp = vm.container.speech()
    val meetUps = vm.container.meetUps
    Surface(Modifier.fillMaxWidth().testTag("meet_up_offer"), shape = RoundedCornerShape(20.dp), shadowElevation = 6.dp, color = Color.Transparent) {
        Column(Modifier.background(Brand.hero).padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                PersonAvatar(m.owner.name, m.owner.picture, size = 40, ring = Brand.Teal, ringWidth = 2)
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                    Text(MeetUps.offerLine(m, sp), color = Color.White, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(meetUps.place(m), color = Brand.Teal, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium,
                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Button(onClick = { Usage.tap("meet_up_join"); meetUps.go(m) }, Modifier.weight(1f).heightIn(min = 48.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Brand.Night)) {
                    Icon(Icons.Filled.Navigation, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp))
                    Text(sp.texts.takeMeThere, fontWeight = FontWeight.Bold)
                }
                TextButton(onClick = { Usage.tap("meet_up_decline"); meetUps.cantMakeIt(m) }) { Text(sp.texts.cantMakeIt, color = Color.White) }
            }
        }
    }
}

/**
 * The meet-up I'm in: who's there, on the way, or can't make it. Under my route there ([goingThere]); on its own when I'm
 * not being guided, with the button that starts it. Leaving or ending it is in the menu.
 */
@Composable
internal fun MeetUpRow(vm: AppViewModel, v: MeetUpNow, goingThere: Boolean) {
    val m = v.active ?: return
    val sp = vm.container.speech()
    val meetUps = vm.container.meetUps
    var menu by remember { mutableStateOf(false) }
    var ending by remember { mutableStateOf(false) }
    val live = m.isLive(Time.now())
    Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface, RoundedCornerShape(18.dp)).testTag("meet_up_row")
        .padding(start = 12.dp, end = 4.dp, top = if (goingThere) 4.dp else 8.dp, bottom = 4.dp)) {
        Row(Modifier.heightIn(min = 40.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.Groups, null, tint = Look.link, modifier = Modifier.size(22.dp))
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                if (!goingThere) Text(meetUps.place(m), style = MaterialTheme.typography.titleSmall, color = Look.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(MeetUps.summary(v, sp), style = MaterialTheme.typography.bodyMedium, fontWeight = if (goingThere && live) FontWeight.Bold else null,
                    color = if (goingThere && live) Look.ink else MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            if (live) Box {
                IconButton(onClick = { Usage.tap("meet_up_menu"); menu = true }, Modifier.testTag("meet_up_menu")) { Icon(Icons.Filled.MoreVert, sp.texts.meetUp) }
                DropdownMenu(menu, { menu = false }, border = Look.menuEdge) {
                    if (m.mine) DropdownMenuItem({ Text(sp.texts.endMeetUp) }, { Usage.tap("meet_up_end"); menu = false; ending = true })
                    else DropdownMenuItem({ Text(sp.texts.cantMakeIt) }, { Usage.tap("meet_up_leave"); menu = false; meetUps.cantMakeIt(m) })
                }
            }
        }
        if (live && !goingThere && m.status == MeetUps.GOING) Button(onClick = { Usage.tap("meet_up_go"); meetUps.go(m) },
            Modifier.fillMaxWidth().padding(top = 8.dp, end = 8.dp, bottom = 6.dp).heightIn(min = 48.dp), colors = Look.blueButton()) {
            Icon(Icons.Filled.Navigation, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text(sp.texts.takeMeThere)
        }
    }
    if (ending) EndMeetUpQuestion(vm, m) { ending = false }
}

/** Called off for everyone: asked first. */
@Composable
internal fun EndMeetUpQuestion(vm: AppViewModel, m: MeetUp, onDone: () -> Unit) {
    val sp = vm.container.speech()
    AlertDialog(onDismissRequest = onDone, title = { Text(sp.texts.endMeetUpForEveryone) },
        confirmButton = { TextButton(onClick = { Usage.tap("meet_up_end_yes"); vm.container.meetUps.end(m); onDone() }) { Text(sp.texts.endMeetUp, color = Look.failed) } },
        dismissButton = { TextButton(onClick = { Usage.tap("meet_up_end_no"); onDone() }) { Text(sp.texts.cancel) } })
}
