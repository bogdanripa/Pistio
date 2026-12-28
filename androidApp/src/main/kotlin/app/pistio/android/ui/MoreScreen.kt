@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package app.pistio.android.ui

import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.material3.ExperimentalMaterial3Api
import app.pistio.android.Usage
import app.pistio.android.data.texts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.pistio.core.map.OsmImporter
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import app.pistio.android.AppViewModel

/** Who made the map: the one place in the app that says so in a tap, now that it isn't on the map. Each opens its licence. */
@Composable
private fun MapCredits() {
    val uri = androidx.compose.ui.platform.LocalUriHandler.current
    Column(Modifier.testTag("map_credits")) {
        listOf(OsmImporter.MAP_CREDIT to OsmImporter.MAP_LICENCE, OsmImporter.RELIEF_CREDIT to OsmImporter.RELIEF_LICENCE).forEach { (credit, licence) ->
            Text(credit, Modifier.fillMaxWidth().clickable { Usage.tap("map_licence"); runCatching { uri.openUri(licence) } }
                .heightIn(min = 48.dp).padding(horizontal = 16.dp, vertical = 14.dp), style = MaterialTheme.typography.bodySmall, color = Look.link)
        }
    }
}

/** Everything that isn't skiing: reminders, improving the map, settings. */
@Composable
fun MoreScreen(vm: AppViewModel) {
    var contributing by remember { mutableStateOf(false) }
    val sp = vm.container.speech()
    var problem by remember { mutableStateOf(false) }
    if (contributing) { ContributeScreen(vm, onBack = { Usage.tap("contribute_back"); contributing = false }); return }
    var notifications by remember { mutableStateOf(false) }
    if (notifications) { NotificationsScreen(vm, onBack = { Usage.tap("notifications_back"); notifications = false }); return }
    Column(Modifier.fillMaxSize()) {
        HeroHeader(sp.texts.pistio, sp.texts.settingsCommunity)
        SettingsSheet(vm) {
            ListItem(headlineContent = { Text(sp.texts.notifications) },
                supportingContent = { Text(sp.texts.chooseWhatPistioTellsYou) },
                leadingContent = { Icon(Icons.Filled.Notifications, null) },
                trailingContent = { Icon(Icons.AutoMirrored.Filled.ArrowForward, null) },
                modifier = Modifier.clickable { Usage.tap("notifications"); notifications = true })
            ListItem(headlineContent = { Text(sp.texts.improveTheMap) },
                supportingContent = { Text(sp.texts.reportClosuresAndQueuesName) },
                leadingContent = { Icon(Icons.Filled.Map, null) },
                trailingContent = { Icon(Icons.AutoMirrored.Filled.ArrowForward, null) },
                modifier = Modifier.clickable { Usage.tap("improve_the_map"); contributing = true })
            ListItem(headlineContent = { Text(sp.texts.reportAProblem) },
                supportingContent = { Text(sp.texts.wrongMapDangerOffensiveContent) },
                leadingContent = { Icon(Icons.Filled.Flag, null) },
                trailingContent = { Icon(Icons.AutoMirrored.Filled.ArrowForward, null) },
                modifier = Modifier.clickable { Usage.tap("report_problem"); problem = true })
            MapCredits()
            HorizontalDivider()
        }
    }
    if (problem) ModalBottomSheet(onDismissRequest = { problem = false }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) { ReportProblemSheet(vm) { problem = false } }
}
