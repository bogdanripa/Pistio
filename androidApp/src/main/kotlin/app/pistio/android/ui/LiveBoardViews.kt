package app.pistio.android.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.pistio.android.Usage
import app.pistio.core.i18n.Speech
import app.pistio.core.live.BoardCard
import app.pistio.core.live.BoardRow
import app.pistio.core.live.BoardStatus
import app.pistio.core.live.LiveBoard

// What a resort says is open (LiveBoard), on a slope's or lift's card and on the resort page. Always with whose word it is.

private val BoardInk = Color(0xFF0B1530)
private val BoardMuted = Color(0xFF5B6475)
private val BoardTile = Color(0xFFEEF2F8)
private val Waiting = Color(0xFFF2A900)

/** The colour next to the word, never instead of it. */
private val BoardStatus?.dot: Color get() = when (this) {
    BoardStatus.OPEN -> Brand.Teal
    BoardStatus.CLOSED -> Brand.Signal
    BoardStatus.HOLD, BoardStatus.SCHEDULED -> Waiting
    null -> Color(0xFFB4BCCB)
}

/** "Open", and under it "The resort · updated 12 min ago". */
@Composable
fun BoardLine(card: BoardCard, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth().semantics(mergeDescendants = true) {}.testTag("board_line")) {
        Box(Modifier.padding(start = 3.dp, top = 5.dp).size(14.dp).background(card.status.dot, CircleShape))
        Spacer(Modifier.width(11.dp))
        Column {
            Text(card.title, color = BoardInk, fontFamily = PistioType.Body, fontWeight = FontWeight.ExtraBold, fontSize = 17.sp, lineHeight = 23.sp)
            Text(card.source, color = BoardMuted, fontFamily = PistioType.Body, fontWeight = FontWeight.Medium, fontSize = 13.sp, lineHeight = 18.sp)
        }
    }
}

/** On the resort page: whose word the counts above are, and every lift and slope one tap away. */
@Composable
fun BoardList(board: LiveBoard, now: Double, sp: Speech, startOpen: Boolean = false) {
    var open by rememberSaveable(board.area) { mutableStateOf(startOpen) }
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(BoardTile)) {
        Row(Modifier.fillMaxWidth().clickable { Usage.tap("board_list", mapOf("open" to !open)); open = !open }.heightIn(min = 56.dp).padding(12.dp).testTag("board_list"),
            verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(sp.texts.boardEveryLiftAndSlope, color = BoardInk, fontFamily = PistioType.Body, fontWeight = FontWeight.Bold, fontSize = 16.sp, lineHeight = 22.sp)
                Text(board.source(now, sp), color = BoardMuted, fontFamily = PistioType.Body, fontWeight = FontWeight.Medium, fontSize = 13.sp, lineHeight = 18.sp)
            }
            Spacer(Modifier.width(8.dp))
            Icon(if (open) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore, null, tint = BoardInk)
        }
        AnimatedVisibility(open) {
            Column(Modifier.padding(start = 12.dp, end = 12.dp, bottom = 14.dp)) {
                BoardRows(sp.texts.lifts, board.rows(lifts = true, now = now, sp = sp))
                BoardRows(sp.texts.slopes, board.rows(lifts = false, now = now, sp = sp))
            }
        }
    }
}

@Composable
private fun BoardRows(title: String, rows: List<BoardRow>) {
    if (rows.isEmpty()) return
    val large = LocalDensity.current.fontScale >= 1.5f
    Text(title.uppercase(), Modifier.padding(top = 10.dp, bottom = 4.dp).semantics { heading() }, color = BoardMuted, fontFamily = PistioType.Body,
        fontWeight = FontWeight.ExtraBold, fontSize = 12.sp, letterSpacing = 1.2.sp)
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        for (r in rows) Row(Modifier.fillMaxWidth().padding(vertical = 6.dp).semantics(mergeDescendants = true) {}, verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(10.dp).background(r.status.dot, CircleShape))
            Spacer(Modifier.width(10.dp))
            // At large text the word goes under the name: side by side, both would break inside words.
            if (large) Column { RowName(r); RowWords(r, end = false) }
            else {
                RowName(r, Modifier.weight(1f))
                Spacer(Modifier.width(10.dp))
                // Only the room it needs, so the name keeps the rest.
                RowWords(r, Modifier.widthIn(max = 130.dp))
            }
        }
    }
}

@Composable
private fun RowName(r: BoardRow, modifier: Modifier = Modifier) {
    Text(r.name, modifier, color = BoardInk, fontFamily = PistioType.Body, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, lineHeight = 20.sp)
}

@Composable
private fun RowWords(r: BoardRow, modifier: Modifier = Modifier, end: Boolean = true) {
    Text(r.words, modifier, color = BoardMuted, fontFamily = PistioType.Body, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, lineHeight = 19.sp,
        textAlign = if (end) TextAlign.End else TextAlign.Start)
}
