package app.pistio.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.pistio.android.AppViewModel
import app.pistio.android.Navigator
import app.pistio.core.routing.Nearby
import app.pistio.core.routing.Need

/** Nearest toilets / food: numbered like the pins on the map, each with "Take me there". */
@Composable
internal fun NearbySheet(vm: AppViewModel, panel: Navigator.NearbyPanel) {
    TrackScreen("nearby_" + panel.need.name.lowercase())
    val s = vm.container.speech()
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 16.dp).navigationBarsPadding(),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(if (panel.need == Need.TOILETS) s.t("Nearest toilets", "Cele mai apropiate toalete") else s.t("Nearest places to eat", "Cele mai apropiate locuri de mâncat"),
            style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = Brand.Navy)
        if (panel.away) Text(s.t("You're not in ${panel.area} yet, so times are from the middle of the area.",
            "Nu sunteți încă în ${panel.area}, așa că timpii sunt din mijlocul domeniului."),
            style = MaterialTheme.typography.bodySmall, color = Color(0xFF5B6475))
        if (panel.options.isEmpty()) Text(panel.summary, style = MaterialTheme.typography.bodyLarge, color = Brand.Navy)
        panel.options.forEachIndexed { i, o ->
            Row(Modifier.fillMaxWidth().background(Brand.Powder, RoundedCornerShape(14.dp)).padding(12.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(30.dp).background(Brand.Blue, CircleShape), contentAlignment = Alignment.Center) {
                    Text("${i + 1}", color = Color.White, fontWeight = FontWeight.Black)
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(Nearby.title(o, s), style = MaterialTheme.typography.titleMedium, color = Brand.Navy, maxLines = 2)
                    Text(Nearby.detail(o, panel.need, s, panel.away), style = MaterialTheme.typography.bodyMedium, color = Color(0xFF5B6475))
                }
                // Away it shows the way from the middle of the area; guidance starts on arrival.
                Button(onClick = { vm.navigator.go(o) }, colors = ButtonDefaults.buttonColors(containerColor = Brand.Blue)) {
                    Text(if (panel.away) s.t("Show the way", "Arată drumul") else s.t("Take me there", "Du-mă acolo"))
                }
            }
        }
    }
}
