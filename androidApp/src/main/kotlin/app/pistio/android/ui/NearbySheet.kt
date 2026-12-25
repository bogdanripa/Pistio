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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.pistio.android.AppViewModel
import app.pistio.android.Usage
import app.pistio.core.guidance.NearbyList
import app.pistio.core.routing.Nearby
import app.pistio.core.routing.NearbyOption
import app.pistio.core.routing.Need

/** Nearest toilets / food: numbered like the pins on the map, each with "Take me there". */
@Composable
internal fun NearbySheet(vm: AppViewModel, panel: NearbyList) {
    TrackScreen("nearby_" + panel.need.name.lowercase())
    val s = vm.container.speech()
    // Large text: the button goes under the words, which then have the row's width.
    val stacked = LocalDensity.current.fontScale > BIG_TEXT
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 16.dp).navigationBarsPadding(),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(if (panel.need == Need.TOILETS) s.texts.nearestToilets else s.texts.nearestPlacesToEat,
            style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = Brand.Navy)
        if (panel.away) Text(s.texts.youreNotInYetSo(panel.area),
            style = MaterialTheme.typography.bodySmall, color = Color(0xFF5B6475))
        if (panel.options.isEmpty()) Text(panel.summary, style = MaterialTheme.typography.bodyLarge, color = Brand.Navy)
        panel.options.forEachIndexed { i, o ->
            Row(Modifier.fillMaxWidth().background(Brand.Powder, RoundedCornerShape(14.dp)).padding(12.dp),
                verticalAlignment = if (stacked) Alignment.Top else Alignment.CenterVertically) {
                Box(Modifier.size(30.dp).background(Brand.Blue, CircleShape), contentAlignment = Alignment.Center) {
                    // Sized by its circle, not by the text size.
                    Text("${i + 1}", color = Color.White, fontWeight = FontWeight.Black, style = MaterialTheme.typography.titleMedium.copy(
                        fontSize = with(LocalDensity.current) { 16.dp.toSp() }, lineHeight = with(LocalDensity.current) { 20.dp.toSp() }))
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(Nearby.title(o, s), style = MaterialTheme.typography.titleMedium, color = Brand.Navy, maxLines = if (stacked) Int.MAX_VALUE else 2)
                    Text(Nearby.detail(o, panel.need, s, panel.away), style = MaterialTheme.typography.bodyMedium, color = Color(0xFF5B6475))
                    if (stacked) GoButton(vm, panel, o, Modifier.padding(top = 8.dp))
                }
                if (!stacked) GoButton(vm, panel, o)
            }
        }
        // Standing at one that isn't in the list.
        if (!panel.away) AddPlaceRow(vm, s, if (panel.need == Need.TOILETS) s.texts.addToiletsHere else s.texts.addRestaurantHere,
            if (panel.need == Need.TOILETS) app.pistio.core.map.PointOfInterest.Kind.TOILETS else app.pistio.core.map.PointOfInterest.Kind.RESTAURANT)
    }
}

/** Away it shows the way from the middle of the area; guidance starts on arrival. */
@Composable
private fun GoButton(vm: AppViewModel, panel: NearbyList, o: NearbyOption, modifier: Modifier = Modifier) {
    val s = vm.container.speech()
    Button(onClick = { Usage.tap("nearby_take_me"); vm.navigator.go(o) }, modifier, colors = ButtonDefaults.buttonColors(containerColor = Brand.Blue)) {
        Text(if (panel.away) s.texts.showTheWay else s.texts.takeMeThere)
    }
}
