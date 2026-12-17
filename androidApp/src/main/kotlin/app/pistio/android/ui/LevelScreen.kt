package app.pistio.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.pistio.android.AppViewModel
import app.pistio.android.data.Ability
import app.pistio.core.routing.SlopeChoice

/** Blue / red / black: Fine, Rather not, Avoid. Used in onboarding and Settings. */
@Composable
internal fun RoutePrefsRows(vm: AppViewModel) {
    val s by vm.settings.state.collectAsStateWithLifecycle()
    val p = s.routePrefs
    @Composable
    fun row(title: String, colour: Color, value: SlopeChoice, set: (SlopeChoice) -> Unit) {
        Column(Modifier.padding(vertical = 6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(12.dp).background(colour, CircleShape)); Spacer(Modifier.width(8.dp))
                Text(title, color = Brand.Navy, style = MaterialTheme.typography.titleSmall)
            }
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(top = 4.dp)) {
                SlopeChoice.entries.forEachIndexed { i, c ->
                    SegmentedButton(value == c, { set(c) }, SegmentedButtonDefaults.itemShape(i, SlopeChoice.entries.size)) { Text(c.en) }
                }
            }
        }
    }
    row("Blue slopes", Color(0xFF1565C0), p.blue) { c -> vm.settings.update { it.copy(routePrefs = it.routePrefs.copy(blue = c)) } }
    row("Red slopes", Color(0xFFD32F2F), p.red) { c -> vm.settings.update { it.copy(routePrefs = it.routePrefs.copy(red = c)) } }
    row("Black slopes", Color.Black, p.black) { c -> vm.settings.update { it.copy(routePrefs = it.routePrefs.copy(black = c)) } }
}

/** First run, after sign-in: "How do you ski?" so Pistio never sends a beginner down a black. */
@Composable
internal fun LevelScreen(vm: AppViewModel) {
    val s by vm.settings.state.collectAsStateWithLifecycle()
    Column(Modifier.fillMaxSize().background(Color.White).safeDrawingPadding().verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text("How do you ski?", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold, color = Brand.Navy)
        Text("Pistio picks routes you'll enjoy. You can change this any time in Settings.", color = Color(0xFF5B6475))
        Ability.entries.forEach { a ->
            val on = s.ability == a
            Column(Modifier.fillMaxWidth().background(if (on) Brand.Blue.copy(alpha = 0.12f) else Brand.Powder, RoundedCornerShape(16.dp))
                .clickable { vm.settings.update { it.withLevel(a) } }.padding(16.dp)) {
                Text(a.label + if (on) "  ✓" else "", style = MaterialTheme.typography.titleMedium, color = Brand.Navy)
                Text(a.blurb, style = MaterialTheme.typography.bodyMedium, color = Color(0xFF5B6475))
            }
        }
        Text("Slopes on my routes", style = MaterialTheme.typography.titleMedium, color = Brand.Navy, modifier = Modifier.padding(top = 6.dp))
        RoutePrefsRows(vm)
        Button({ vm.settings.update { it.copy(askedLevel = true) } }, Modifier.fillMaxWidth().height(50.dp),
            colors = ButtonDefaults.buttonColors(containerColor = Brand.Blue)) { Text("Done") }
        TextButton({ vm.settings.update { it.copy(askedLevel = true) } }, Modifier.fillMaxWidth()) { Text("Skip", color = Color(0xFF5B6475)) }
    }
}
