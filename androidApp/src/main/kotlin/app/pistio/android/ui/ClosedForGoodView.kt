package app.pistio.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Block
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.pistio.android.Usage
import app.pistio.core.community.ClosedForGoodCard

/** "Closed for good?" under "Report a problem", from anywhere, and on the slope card once someone said so: what's known, "It's closed" / "It still runs", and Undo. */
@Composable
internal fun ClosedForGoodView(card: ClosedForGoodCard, onClosed: () -> Unit, onRuns: () -> Unit, onUndo: () -> Unit) {
    val ink = if (card.off) Color.White else MaterialTheme.colorScheme.onSurface
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp))
        .background(if (card.off) Brand.Navy else MaterialTheme.colorScheme.surface).padding(14.dp).testTag("closed_for_good"),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.size(44.dp).background(if (card.off) Color.White.copy(alpha = 0.18f) else Color(0xFF475569), RoundedCornerShape(12.dp)),
                contentAlignment = Alignment.Center) {
                Icon(Icons.Filled.Block, null, tint = Color.White, modifier = Modifier.size(24.dp))
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(card.title.uppercase(), color = ink, fontFamily = PistioType.Display, fontSize = 20.sp, lineHeight = 26.sp,
                    letterSpacing = 0.6.sp, modifier = Modifier.semantics { heading() })
                Text(card.text, color = ink.copy(alpha = 0.85f), fontFamily = PistioType.Body, fontWeight = FontWeight.SemiBold,
                    fontSize = 14.sp, lineHeight = 20.sp, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            }
        }
        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            card.closed?.let { Choice("closed", it, Brand.Blue, Color.White, null, Modifier.weight(1f).testTag("closed_for_good_yes"), onClosed) }
            card.runs?.let {
                Choice("runs", it, Color.Transparent, ink, ink.copy(alpha = 0.35f), Modifier.weight(1f).testTag("closed_for_good_no"), onRuns)
            }
            card.undo?.let {
                Choice("undo", it, Color.Transparent, if (card.off) Brand.Teal else ink, if (card.off) Brand.Teal else ink.copy(alpha = 0.35f),
                    Modifier.weight(1f).testTag("closed_for_good_undo"), onUndo)
            }
        }
    }
}

@Composable
private fun Choice(control: String, text: String, fill: Color, ink: Color, edge: Color?, modifier: Modifier, onClick: () -> Unit) {
    val shape = RoundedCornerShape(16.dp)
    Box(modifier.fillMaxHeight().heightIn(min = 48.dp).clip(shape).background(fill)
        .border(if (edge == null) 0.dp else 1.5.dp, edge ?: Color.Transparent, shape)
        .clickable(role = Role.Button) { Usage.tap("closed_for_good", mapOf("answer" to control)); onClick() }.padding(horizontal = 12.dp, vertical = 10.dp), contentAlignment = Alignment.Center) {
        Text(text, color = ink, fontFamily = PistioType.Body, fontWeight = FontWeight.ExtraBold, fontSize = 15.sp, textAlign = TextAlign.Center)
    }
}
