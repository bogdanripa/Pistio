package app.pistio.android.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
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
import app.pistio.core.routing.HoursRow

// What a resort says is open (LiveBoard), on a slope's or lift's card and on the resort page. Always with whose word it is.

private val BoardInk: Color @Composable get() = Look.pair(Color(0xFF0B1530), Color.White)
private val BoardMuted: Color @Composable get() = Look.grey
private val BoardTile: Color @Composable get() = Look.tile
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

/**
 * On the resort page: whose word the counts above are, and every lift and slope one tap away. [onPick]: a line tapped,
 * with its piece on our map. [headings]: where "Lifts" and "Slopes" stand on the screen, for the counts to scroll to.
 */
@Composable
fun BoardList(board: LiveBoard, now: Double, sp: Speech, open: Boolean, onOpen: (Boolean) -> Unit, onPick: (way: String, row: BoardRow) -> Unit,
    headings: MutableMap<Boolean, Float> = mutableMapOf()) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(BoardTile)) {
        Row(Modifier.fillMaxWidth().clickable(role = Role.Button) { Usage.tap("board_list", mapOf("area" to board.area, "open" to !open)); onOpen(!open) }
            .heightIn(min = 56.dp).padding(12.dp).testTag("board_list"), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(sp.texts.boardEveryLiftAndSlope, color = BoardInk, fontFamily = PistioType.Body, fontWeight = FontWeight.Bold, fontSize = 16.sp, lineHeight = 22.sp)
                Text(board.source(now, sp), color = BoardMuted, fontFamily = PistioType.Body, fontWeight = FontWeight.Medium, fontSize = 13.sp, lineHeight = 18.sp)
            }
            Spacer(Modifier.width(8.dp))
            Icon(if (open) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore, null, tint = BoardInk)
        }
        // Seen without unfolding the list: whoever keeps the list gets their visitors.
        val page = board.page
        val name = board.pageName
        if (page != null && name != null) {
            val uri = LocalUriHandler.current
            Row(Modifier.clip(RoundedCornerShape(10.dp)).clickable { Usage.tap("board_source", mapOf("area" to board.area)); runCatching { uri.openUri(page) } }
                .heightIn(min = 48.dp).padding(horizontal = 12.dp).testTag("board_source"), verticalAlignment = Alignment.CenterVertically) {
                Text(name, Modifier.weight(1f, fill = false), color = Look.link, fontFamily = PistioType.Body, fontWeight = FontWeight.Bold, fontSize = 14.sp, lineHeight = 19.sp)
                Spacer(Modifier.width(5.dp))
                Icon(Icons.AutoMirrored.Filled.OpenInNew, null, Modifier.size(15.dp), tint = Look.link)
            }
        }
        // From the top: the headings then stand where they stay while it unfolds.
        AnimatedVisibility(open, enter = fadeIn() + expandVertically(expandFrom = Alignment.Top), exit = fadeOut() + shrinkVertically(shrinkTowards = Alignment.Top)) {
            Column(Modifier.padding(start = 12.dp, end = 12.dp, bottom = 14.dp)) {
                for (lifts in listOf(true, false)) BoardRows(if (lifts) sp.texts.lifts else sp.texts.slopes, board.rows(lifts, now, sp), sp, onPick) { headings[lifts] = it }
            }
        }
    }
}

@Composable
private fun BoardRows(title: String, rows: List<BoardRow>, sp: Speech, onPick: (String, BoardRow) -> Unit, headingAt: (Float) -> Unit) {
    if (rows.isEmpty()) return
    Text(title.uppercase(), Modifier.onGloballyPositioned { headingAt(it.positionInRoot().y) }.padding(top = 10.dp, bottom = 4.dp).semantics { heading() },
        color = BoardMuted, fontFamily = PistioType.Body, fontWeight = FontWeight.ExtraBold, fontSize = 12.sp, letterSpacing = 1.2.sp)
    for (r in rows) WayLine(r.name, r.words, r.status.dot, sp, r.way?.let { w -> { onPick(w, r) } })
}

/** Every lift's hours, under the resort's own on its page. A tap opens the lift on the map. */
@Composable
fun HoursList(rows: List<HoursRow>, sp: Speech, onPick: (way: String) -> Unit) {
    Column(Modifier.padding(start = 12.dp, end = 12.dp, bottom = 8.dp)) {
        for (r in rows) WayLine(r.name, r.words, null, sp, r.way?.let { w -> { onPick(w) } })
    }
}

/** A slope or lift by name and what's said about it. With [go], it's a button with a chevron; without (it isn't on our map), plain text. */
@Composable
private fun WayLine(name: String, words: String, dot: Color?, sp: Speech, go: (() -> Unit)?) {
    val large = LocalDensity.current.fontScale >= 1.5f
    val haptics = LocalHapticFeedback.current
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
        .then(if (go == null) Modifier.semantics(mergeDescendants = true) {}
            else Modifier.clickable(onClickLabel = sp.texts.showOnMap, role = Role.Button) { haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove); go() }.testTag("way_line")) // usage: resort_way, by the resort page
        .heightIn(min = 48.dp).padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        if (dot != null) {
            Box(Modifier.size(10.dp).background(dot, CircleShape))
            Spacer(Modifier.width(10.dp))
        }
        // At large text the word goes under the name: side by side, both would break inside words.
        if (large) Column(Modifier.weight(1f)) { RowName(name); RowWords(words, end = false) }
        else {
            RowName(name, Modifier.weight(1f))
            Spacer(Modifier.width(10.dp))
            // Only the room it needs, so the name keeps the rest.
            RowWords(words, Modifier.widthIn(max = 130.dp))
        }
        // Its room is kept on a line that opens nothing, so the words stay in one column.
        if (go != null) Icon(Icons.Filled.ChevronRight, null, Modifier.size(20.dp), tint = BoardMuted) else Spacer(Modifier.width(20.dp))
    }
}

@Composable
private fun RowName(name: String, modifier: Modifier = Modifier) {
    Text(name, modifier, color = BoardInk, fontFamily = PistioType.Body, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, lineHeight = 20.sp)
}

@Composable
private fun RowWords(words: String, modifier: Modifier = Modifier, end: Boolean = true) {
    Text(words, modifier, color = BoardMuted, fontFamily = PistioType.Body, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, lineHeight = 19.sp,
        textAlign = if (end) TextAlign.End else TextAlign.Start)
}
