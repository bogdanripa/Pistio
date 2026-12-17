package app.pistio.android.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.pistio.android.AppViewModel
import app.pistio.android.BuildConfigShim
import app.pistio.core.Time
import app.pistio.core.community.ProblemKind
import app.pistio.core.community.ProblemReport
import app.pistio.core.map.MapWay
import app.pistio.core.map.PointOfInterest

/**
 * "Report a problem": wrong map, danger, wrong hut info, a bad community report or name, offensive
 * content, or the app misbehaving. About a slope or lift, a hut, or in general.
 */
@Composable
fun ReportProblemSheet(vm: AppViewModel, way: MapWay? = null, poi: PointOfInterest? = null, contributionId: String? = null, onDone: () -> Unit) {
    val sp = vm.container.speech()
    val kinds = when {
        way != null -> ProblemReport.forWay
        poi != null -> ProblemReport.forPoi
        else -> ProblemReport.general
    }
    var kind by remember { mutableStateOf<ProblemKind?>(if (contributionId != null) ProblemKind.BAD_REPORT else null) }
    var text by remember { mutableStateOf("") }
    var sent by remember { mutableStateOf(false) }
    Column(Modifier.padding(horizontal = 20.dp).verticalScroll(rememberScrollState()).navigationBarsPadding(),
        verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(sp.t("Report a problem", "Raportează o problemă").uppercase(), style = MaterialTheme.typography.headlineMedium)
        val about = way?.let { sp.shortName(it) } ?: poi?.let { it.name ?: it.displayName }
        about?.let { Text(sp.t("About $it", "Despre $it"), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        if (sent) {
            Text(sp.t("Thanks! Reports like this keep Pistio right for everyone. We'll look at it.",
                "Mulțumim! Rapoartele ca acesta țin Pistio corect pentru toți. Ne uităm."), style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(vertical = 12.dp))
            Button(onClick = onDone, modifier = Modifier.fillMaxWidth()) { Text(sp.t("Done", "Gata")) }
            return@Column
        }
        kinds.forEach { k ->
            Row(Modifier.fillMaxWidth().selectable(kind == k, onClick = { kind = k }).padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                RadioButton(kind == k, onClick = { kind = k })
                Column {
                    Text(k.label(sp), style = MaterialTheme.typography.titleSmall)
                    k.hint(sp).takeIf { it.isNotEmpty() && kind == k }?.let {
                        Text(it, style = MaterialTheme.typography.bodySmall, color = if (k == ProblemKind.DANGER) Brand.Signal else MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
        OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth(), minLines = 3,
            label = { Text(sp.t("What's wrong? (optional)", "Ce nu e în regulă? (opțional)")) })
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = onDone) { Text(sp.t("Cancel", "Anulează")) }
            Button(enabled = kind != null, onClick = {
                val k = kind ?: return@Button
                val map = vm.mapState.value?.first
                vm.container.problems.submit(ProblemReport.create(k, text, vm.container.userId, Time.now(), map?.id, way?.id, poi?.id,
                    contributionId, vm.tracker.state.value.lastPoint?.coordinate ?: poi?.coordinate ?: way?.geometry?.firstOrNull(),
                    "android ${BuildConfigShim.VERSION}"))
                // Something someone added is wrong or offensive: stop showing it to me right away.
                if (contributionId != null && (k == ProblemKind.OFFENSIVE || k == ProblemKind.BAD_REPORT)) {
                    vm.contributions.dispute(contributionId, vm.container.userId)
                }
                sent = true
            }) { Text(sp.t("Send report", "Trimite")) }
        }
        Text(sp.t("Reports stay on your phone until Pistio's servers are live, then they're sent.",
            "Rapoartele rămân pe telefon până pornesc serverele Pistio, apoi se trimit."),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        androidx.compose.foundation.layout.Spacer(Modifier.padding(8.dp))
    }
}
