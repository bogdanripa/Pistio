package app.pistio.android.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import app.pistio.core.i18n.Lang
import app.pistio.core.i18n.Speech
import app.pistio.core.map.PisteMapStyle
import app.pistio.core.map.PointOfInterest
import app.pistio.core.map.Provenance
import app.pistio.core.map.ResortMap
import app.pistio.core.map.ToiletLevel

/** A hut, bar or WC: what it is, whether the toilets need stairs, and a one-tap report to fix that. */
@Composable
fun PoiSheet(poi: PointOfInterest, ro: Boolean, map: ResortMap?, onGo: (() -> Unit)?, onReport: (ToiletLevel?) -> Unit, onProblem: () -> Unit = {}) {
    TrackScreen("poi_sheet")
    fun t(en: String, r: String) = if (ro) r else en
    val name = Speech.of(if (ro) Lang.RO else Lang.EN).poiName(poi, map)
    Column(Modifier.padding(16.dp).navigationBarsPadding(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(name.replaceFirstChar { it.uppercase() }, style = MaterialTheme.typography.titleLarge)
        Text(when (poi.kind) {
            PointOfInterest.Kind.RESTAURANT -> t("Mountain restaurant", "Restaurant pe munte")
            PointOfInterest.Kind.BAR -> t("Bar / café", "Bar / cafenea")
            PointOfInterest.Kind.TOILETS -> t("Toilets", "Toalete")
            else -> name.replaceFirstChar { it.uppercase() }
        }, style = MaterialTheme.typography.bodyMedium)
        val (line, colour) = when {
            poi.toilets == false -> t("No toilets", "Fără toalete") to Color.Gray
            !poi.hasToilets -> t("Toilets: nobody has said yet", "Toalete: încă nu știm") to Color.Gray
            poi.toiletLevel == ToiletLevel.SLOPE_LEVEL && poi.toiletSource == Provenance.INFERRED ->
                t("WC probably at slope level (step-free)", "WC probabil la nivelul pârtiei (fără trepte)") to Color(PisteMapStyle.WC_SLOPE_LEVEL.toInt())
            poi.toiletLevel == ToiletLevel.SLOPE_LEVEL -> t("WC at slope level: no stairs", "WC la nivelul pârtiei: fără scări") to Color(PisteMapStyle.WC_SLOPE_LEVEL.toInt())
            poi.toiletLevel == ToiletLevel.STAIRS -> t("WC up or down stairs", "WC pe scări") to Color(PisteMapStyle.WC.toInt())
            else -> t("WC: stairs or not? Nobody has said yet", "WC: cu scări sau nu? Încă nu știm") to Color(PisteMapStyle.WC.toInt())
        }
        Text(line, color = colour, style = MaterialTheme.typography.titleSmall)
        // Null when I'm not here (exploring another area): nothing to take me there from.
        onGo?.let { go -> Button(onClick = go, modifier = Modifier.fillMaxWidth()) { Text(t("Take me there", "Du-mă acolo")) } }
        Text(t("Been to the toilets here?", "Ai fost la toaleta de aici?"), style = MaterialTheme.typography.labelLarge)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { onReport(ToiletLevel.SLOPE_LEVEL) }) { Text(t("Slope level", "La nivel")) }
            OutlinedButton(onClick = { onReport(ToiletLevel.STAIRS) }) { Text(t("Stairs", "Scări")) }
            OutlinedButton(onClick = { onReport(null) }) { Text(t("None", "Nu are")) }
        }
        androidx.compose.material3.TextButton(onClick = onProblem) { Text(t("Report a problem", "Raportează o problemă")) }
    }
}
