package app.pistio.android.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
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
import app.pistio.android.Usage
import app.pistio.core.map.PisteMapStyle
import app.pistio.android.data.AppLanguage
import app.pistio.android.data.texts
import app.pistio.core.map.PointOfInterest
import app.pistio.core.map.Provenance
import app.pistio.core.map.ResortMap
import app.pistio.core.map.ToiletLevel

/** A hut, bar, WC or ski rental: what it is, whether the toilets need stairs, and a one-tap report to fix that. [onUndo]: I added it myself. */
@Composable
fun PoiSheet(poi: PointOfInterest, map: ResortMap?, onGo: (() -> Unit)?, onReport: (ToiletLevel?) -> Unit, onProblem: () -> Unit = {}, onUndo: (() -> Unit)? = null) {
    TrackScreen("poi_sheet")
    val name = AppLanguage.speech.poiName(poi, map)
    Column(Modifier.padding(16.dp).navigationBarsPadding(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(name.replaceFirstChar { it.uppercase() }, style = MaterialTheme.typography.titleLarge)
        Text(when (poi.kind) {
            PointOfInterest.Kind.RESTAURANT -> texts.mountainRestaurant
            PointOfInterest.Kind.BAR -> texts.barCaf
            PointOfInterest.Kind.TOILETS -> texts.toilets
            PointOfInterest.Kind.RENTAL -> texts.poiRental.replaceFirstChar { it.uppercase() }
            else -> name.replaceFirstChar { it.uppercase() }
        }, style = MaterialTheme.typography.bodyMedium)
        val rental = poi.kind == PointOfInterest.Kind.RENTAL // nobody goes there for its toilets
        val (line, colour) = when {
            poi.toilets == false -> texts.noToilets to Look.grey
            !poi.hasToilets -> texts.toiletsNobodyHasSaidYet to Look.grey
            poi.toiletLevel == ToiletLevel.SLOPE_LEVEL && poi.toiletSource == Provenance.INFERRED ->
                texts.wcProbablyAtSlopeLevel to Look.pair(Color(PisteMapStyle.WC_SLOPE_LEVEL.toInt()), Color(0xFF4FD69C))
            poi.toiletLevel == ToiletLevel.SLOPE_LEVEL -> texts.wcAtSlopeLevelNo to Look.pair(Color(PisteMapStyle.WC_SLOPE_LEVEL.toInt()), Color(0xFF4FD69C))
            poi.toiletLevel == ToiletLevel.STAIRS -> texts.wcUpOrDownStairs to Look.pair(Color(PisteMapStyle.WC.toInt()), Look.ink)
            else -> texts.wcStairsOrNotNobody to Look.pair(Color(PisteMapStyle.WC.toInt()), Look.ink)
        }
        if (!rental) Text(line, color = colour, style = MaterialTheme.typography.titleSmall)
        // From afar this previews the way, from a start picked on the map.
        onGo?.let { go -> Button(onClick = { Usage.tap("poi_take_me"); go() }, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp), colors = Look.blueButton()) { Text(texts.takeMeThere, style = MaterialTheme.typography.titleMedium) } }
        // Only on my map so far: there's nobody to correct, but I can take it back.
        if (onUndo != null) {
            WithUndo(AppLanguage.speech, onUndo) { FixHint(texts.placeByYou, it) }
            return@Column
        }
        if (!rental) Text(texts.beenToTheToiletsHere, style = MaterialTheme.typography.labelLarge)
        if (!rental) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { Usage.tap("toilets_slope_level"); onReport(ToiletLevel.SLOPE_LEVEL) }) { Text(texts.slopeLevel) }
            OutlinedButton(onClick = { Usage.tap("toilets_stairs"); onReport(ToiletLevel.STAIRS) }) { Text(texts.toiletStairs) }
            OutlinedButton(onClick = { Usage.tap("toilets_none"); onReport(null) }) { Text(texts.toiletNone) }
        }
        androidx.compose.material3.TextButton(onClick = { Usage.tap("report_problem"); onProblem() }) { Text(texts.reportAProblem) }
    }
}
