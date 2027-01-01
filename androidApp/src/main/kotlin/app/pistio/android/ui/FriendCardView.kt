package app.pistio.android.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.AccessTime
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Directions
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Event
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.PanTool
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.PriorityHigh
import androidx.compose.material.icons.filled.Restaurant
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SentimentSatisfied
import androidx.compose.material.icons.filled.SportsBar
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.pistio.android.Usage
import app.pistio.core.Coordinate
import app.pistio.core.events.EventLinks
import app.pistio.core.i18n.Speech
import app.pistio.core.social.BatteryGauge
import app.pistio.core.social.Bond
import app.pistio.core.social.CardNumber
import app.pistio.core.social.FriendCard
import app.pistio.core.social.QuickCode
import app.pistio.core.social.QuickMessage
import app.pistio.core.social.QuickMessages
import app.pistio.core.social.QuickSuggestion
import app.pistio.core.social.Receipt
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** Everything the friend card shows (worked out in [FriendSheet], so this file only draws). */
data class FriendCardState(
    val name: String,
    val picture: String?,
    /** "Live · 1 min ago", "Last seen 25 min ago", "Location paused"… */
    val kicker: String,
    /** Their position is recent: the ring round the photo is teal. */
    val live: Boolean,
    val distance: CardNumber? = null,
    val place: String? = null,
    val placeLabel: String = "",
    val battery: Int? = null,
    val charging: Boolean = false,
    val batteryTone: BatteryGauge.Tone = BatteryGauge.Tone.GOOD,
    val batteryLabel: String = "",
    /** "Heading to Fortini · ETA ~4 min", only while they're going somewhere. */
    val heading: String? = null,
    val messages: List<QuickMessage> = emptyList(),
    val suggestions: List<QuickSuggestion> = emptyList(),
    /** "≈ 9 min · 1 lift" under "Take me there"; the button itself shows with [canTakeMe]. */
    val way: String? = null,
    val canTakeMe: Boolean = false,
    val canShowOnMap: Boolean = false,
    /** Not a friend yet (someone from a group): "Add friend" as the header's last row. */
    val bond: Bond = Bond.FRIENDS,
    /** Why the request didn't go ("Couldn't reach Pistio…"). */
    val bondNote: String? = null,
)

private val Glass = Color(0xD11A2338)
internal val OnNight = Color(0xFFC5D0E6)
private val Muted: Color @Composable get() = Look.muted
private val Line: Color @Composable get() = Look.line
private val BatteryEmpty = Color(0xFF8E9BB5)

/** "Quick message", "Get together": Anton 20, like the slope card's section titles. */
@Composable
internal fun FriendCardHeading(text: String) = Text(text.uppercase(), color = Look.ink, fontFamily = PistioType.Display, fontSize = 20.sp,
    lineHeight = 26.sp, letterSpacing = 0.6.sp, modifier = Modifier.semantics { heading() })

/**
 * The friend card (approved mockup, Dec 22): dark header with who, how far, where and battery; the conversation;
 * one-tap messages as tiles and "Write your own"; GET TOGETHER; and a quiet "Remove friend" and "Report or block".
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun FriendCardView(
    s: FriendCardState, meId: String, sp: Speech, time: (Double) -> String,
    onSend: (QuickSuggestion) -> Unit,
    /** False keeps the box open with its words (the rules must be agreed to first, or nothing was typed). */
    onSendText: (String) -> Boolean,
    /** Opens the box; false when the rules dialog has to come first. */
    canWrite: () -> Boolean,
    writing: Boolean, setWriting: (Boolean) -> Unit,
    onAddFriend: () -> Unit,
    onPin: (QuickMessage, Coordinate) -> Unit,
    onTakeMe: () -> Unit, onShowOnMap: () -> Unit, onReportOrBlock: () -> Unit,
    /** Null: not a friend, nothing to remove. */
    onRemove: (() -> Unit)?,
    avatar: @Composable () -> Unit,
) {
    Column {
        Header(s, sp, onAddFriend, avatar)
        Column(Modifier.padding(start = 20.dp, end = 20.dp, top = 20.dp, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
            if (s.messages.isNotEmpty()) {
                Conversation(s.messages, meId, sp, time, onPin)
                Box(Modifier.fillMaxWidth().height(2.dp).background(Line, RoundedCornerShape(1.dp)))
            }
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (s.messages.isEmpty()) FriendCardHeading(QuickMessages.sectionTitle(sp))
                Tiles(s.suggestions, onSend)
                if (writing) WriteBox(FriendCard.placeholder(s.name, sp), sp, onSendText) { setWriting(false) }
                else Tile("write_your_own", Icons.Filled.Edit, FriendCard.writeYourOwn(sp), false, Modifier.fillMaxWidth().testTag("write_your_own")) { if (canWrite()) setWriting(true) }
            }
            if (s.canShowOnMap) Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                FriendCardHeading(FriendCard.getTogether(sp))
                val stack = LocalDensity.current.fontScale > BIG_TEXT
                val buttons: @Composable (Modifier) -> Unit = { m ->
                    if (s.canTakeMe) WayButton("friend_take_me", Icons.Filled.Directions, FriendCard.takeMeThere(sp), s.way, true, m.testTag("take_me_there"), onTakeMe)
                    WayButton("friend_show_on_map", Icons.Filled.Map, FriendCard.showOnMap(sp), null, false, m.testTag("showOnMap"), onShowOnMap)
                }
                if (stack) Column(verticalArrangement = Arrangement.spacedBy(10.dp)) { buttons(Modifier.fillMaxWidth()) }
                else Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(10.dp)) { buttons(Modifier.weight(1f).fillMaxHeight()) }
            }
            // Side by side, or one under the other when the words don't fit.
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                onRemove?.let { QuietButton(sp.texts.removeFriend, "remove_friend", it) }
                QuietButton(FriendCard.reportOrBlock(sp), "report_or_block", onReportOrBlock)
            }
        }
    }
}

@Composable
private fun QuietButton(title: String, tag: String, onClick: () -> Unit) =
    Text(title, color = Muted, fontFamily = PistioType.Body, fontWeight = FontWeight.Bold, fontSize = 13.sp,
        textAlign = TextAlign.Center, modifier = Modifier.clip(RoundedCornerShape(24.dp)).clickable(role = Role.Button) { Usage.tap(tag); onClick() }
            .testTag(tag).heightIn(min = 48.dp).padding(horizontal = 16.dp, vertical = 14.dp))

/** Above this text size the pairs of tiles and buttons go one under the other, so no word gets squeezed. */
internal const val BIG_TEXT = 1.3f

@Composable
private fun Header(s: FriendCardState, sp: Speech, onAddFriend: () -> Unit, avatar: @Composable () -> Unit) {
    Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(bottomStart = 28.dp, bottomEnd = 28.dp)).background(Brand.Night).drawBehind {
        // Snowboard-graphic stripes, drawn (not laid out) so they never change the header's height.
        fun stripe(color: Color, right: Float, top: Float, width: Float) {
            val w = width.dp.toPx(); val h = 300.dp.toPx()
            val x = size.width - right.dp.toPx() - w; val y = top.dp.toPx()
            rotate(-28f, pivot = Offset(x + w / 2, y + h / 2)) { drawRect(color, Offset(x, y), Size(w, h)) }
        }
        stripe(Brand.Teal, -142f, -100f, 160f)
        stripe(Brand.Blue, 15f, -55f, 14f)
    }) {
        Column(Modifier.padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 20.dp)) {
            // The sheet's grabber, on the header itself so the stripes run up to the edge.
            Box(Modifier.align(Alignment.CenterHorizontally).size(width = 40.dp, height = 5.dp).background(Color.White.copy(alpha = 0.35f), RoundedCornerShape(3.dp)))
            Spacer(Modifier.height(18.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                avatar()
                Column(Modifier.weight(1f).padding(start = 14.dp, end = 52.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(s.kicker, color = Brand.Teal, fontFamily = PistioType.Body, fontWeight = FontWeight.ExtraBold, fontSize = 13.sp, lineHeight = 17.sp)
                    FitText(s.name.uppercase(), color = Color.White, fontFamily = PistioType.Display, fontSize = 32.sp,
                        style = TextStyle(lineHeight = 36.sp), maxLines = 4, minScale = 0.6f, modifier = Modifier.semantics { heading() })
                }
            }
            if (s.distance != null || s.place != null || s.battery != null) {
                Spacer(Modifier.height(16.dp))
                // At a large text size the slope's name gets its own line, so it never breaks inside a word.
                val ownLine = LocalDensity.current.fontScale > BIG_TEXT
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    s.distance?.let { d ->
                        Column(Modifier.widthIn(min = 72.dp).semantics(mergeDescendants = true) {}) {
                            Row(Modifier.heightIn(min = STAT)) {
                                Text(d.value, color = Color.White, fontFamily = PistioType.Display, fontSize = 28.sp, lineHeight = 31.sp, modifier = Modifier.alignByBaseline())
                                Text(d.unit, color = Color.White, fontFamily = PistioType.Display, fontSize = 15.sp, modifier = Modifier.alignByBaseline().padding(start = 2.dp))
                            }
                            StatLabel(FriendCard.away(sp))
                        }
                    }
                    if (ownLine) Spacer(Modifier.weight(1f)) else s.place?.let { Place(it, s.placeLabel, Modifier.weight(1f)) }
                    s.battery?.let { b ->
                        Column(Modifier.semantics(mergeDescendants = true) { contentDescription = "${FriendCard.batteryName(sp)} $b%" }) {
                            Box(Modifier.heightIn(min = STAT), contentAlignment = Alignment.CenterStart) { Battery(b, s.charging, s.batteryTone) }
                            StatLabel(s.batteryLabel)
                        }
                    }
                }
                if (ownLine) s.place?.let { Place(it, s.placeLabel, Modifier.padding(top = 12.dp)) }
            }
            s.heading?.let {
                Row(Modifier.padding(top = 16.dp).fillMaxWidth().background(Glass, RoundedCornerShape(14.dp)).padding(horizontal = 12.dp, vertical = 10.dp)
                    .testTag("friendHeading"), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.Flag, null, Modifier.size(20.dp), tint = Brand.Teal)
                    Text(it, Modifier.padding(start = 10.dp), color = Color.White, fontFamily = PistioType.Body, fontWeight = FontWeight.SemiBold,
                        fontSize = 14.sp, lineHeight = 19.sp)
                }
            }
            if (s.bond != Bond.FRIENDS) AddFriend(s.bond, s.bondNote, sp, onAddFriend)
        }
    }
}

private val STAT = 32.dp

@Composable
private fun Place(name: String, label: String, modifier: Modifier) = Column(modifier.semantics(mergeDescendants = true) {}) {
    Box(Modifier.heightIn(min = STAT), contentAlignment = Alignment.CenterStart) { PlaceName(name) }
    StatLabel(label)
}

@Composable
private fun StatLabel(text: String) = Text(text, color = OnNight, fontFamily = PistioType.Body, fontWeight = FontWeight.SemiBold, fontSize = 13.sp,
    lineHeight = 17.sp, modifier = Modifier.padding(top = 2.dp))

/** "RED 77" big; longer names smaller on one line, then two small lines ("RED 66 RASTKOGEL PANORAMAABFAHRT"). */
@Composable
private fun PlaceName(name: String) {
    var step by remember(name) { mutableStateOf(0) }
    val (size, lines) = listOf(28 to 1, 24 to 1, 20 to 1, 15 to 2, 13 to 3)[step]
    Text(name, color = Color.White, fontFamily = PistioType.Display, fontSize = size.sp, lineHeight = (size + 3).sp, maxLines = lines, softWrap = lines > 1,
        overflow = if (step == 4) androidx.compose.ui.text.style.TextOverflow.Ellipsis else androidx.compose.ui.text.style.TextOverflow.Clip,
        onTextLayout = { if (it.hasVisualOverflow && step < 4) step++ })
}

/** An iPhone-style battery: filled to its level, the number on it. */
@Composable
private fun Battery(percent: Int, charging: Boolean, tone: BatteryGauge.Tone) {
    val fill = when (tone) { BatteryGauge.Tone.CRITICAL -> Brand.Signal; BatteryGauge.Tone.STALE -> OnNight; else -> Brand.Teal }
    val level = BatteryGauge.level(percent).toFloat()
    val scale = LocalDensity.current.fontScale.coerceIn(1f, 1.5f)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.size(52.dp * scale, 27.dp * scale).clip(RoundedCornerShape(9.dp * scale))
            .background(Brush.horizontalGradient(0f to fill, level to fill, level to BatteryEmpty, 1f to BatteryEmpty)),
            horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
            Text("$percent", color = Brand.Night, fontFamily = PistioType.Body, fontWeight = FontWeight.ExtraBold,
                // The size follows the glyph, which already grows with the text size.
                fontSize = (18 * scale / LocalDensity.current.fontScale).sp, maxLines = 1)
            if (charging) Text("⚡", fontSize = (11 * scale / LocalDensity.current.fontScale).sp, color = Brand.Night)
        }
        Box(Modifier.padding(start = 2.dp).size(4.dp, 10.dp).background(BatteryEmpty, RoundedCornerShape(topEnd = 4.dp, bottomEnd = 4.dp)))
    }
}

@Composable
private fun Conversation(messages: List<QuickMessage>, meId: String, sp: Speech, time: (Double) -> String, onPin: (QuickMessage, Coordinate) -> Unit) {
    var all by rememberSaveable { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.testTag("conversation")) {
        if (!all && messages.size > FriendCard.SHOWN) Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            Text(FriendCard.earlier(sp), color = Look.link, fontFamily = PistioType.Body, fontWeight = FontWeight.Bold, fontSize = 13.sp,
                modifier = Modifier.clip(RoundedCornerShape(24.dp)).clickable(role = Role.Button) { Usage.tap("earlier_messages"); all = true }.heightIn(min = 48.dp).padding(horizontal = 16.dp, vertical = 14.dp))
        }
        (if (all) messages else messages.takeLast(FriendCard.SHOWN)).forEach { m ->
            androidx.compose.runtime.key(m.id) { Bubble(m, m.fromId == meId, sp, time(m.at), onPin) }
        }
    }
}

/** Opens an event someone sent, by its address. */
val LocalOpenEvent = staticCompositionLocalOf<(String) -> Unit> { {} }

/** One message. Slide it to see when it was sent; a pinned one opens the way there. [go]: a meet-up that's on, with "Take me there" on it. */
@Composable
internal fun Bubble(m: QuickMessage, mine: Boolean, sp: Speech, time: String, onPin: (QuickMessage, Coordinate) -> Unit, go: Boolean = false) {
    val max = with(LocalDensity.current) { 64.dp.toPx() * fontScale.coerceAtMost(1.5f) }
    val dx = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val help = m.quickCode == QuickCode.NEED_HELP
    val bg = when { help -> Brand.Signal; mine -> Brand.Teal; else -> Look.card }
    val fg = if (help || mine) Brand.Night else Look.ink
    // An event someone sent: a tap opens it.
    val event = remember(m.text) { m.text?.let(EventLinks::inMessage) }
    val openEvent = LocalOpenEvent.current
    val said = QuickMessages.text(m, sp)
    val receipt = if (mine) m.receipt else null
    Column(Modifier.fillMaxWidth(), horizontalAlignment = if (mine) Alignment.End else Alignment.Start) {
        Box(Modifier.fillMaxWidth().draggable(rememberDraggableState { d ->
            // Mine slides left, theirs right: always into the empty side.
            scope.launch { dx.snapTo((dx.value + if (mine) -d else d).coerceIn(0f, max)) }
        }, Orientation.Horizontal, onDragStopped = { dx.animateTo(0f) })) {
            Text(time, color = Muted, fontFamily = PistioType.Body, fontWeight = FontWeight.Bold, fontSize = 13.sp, maxLines = 1,
                modifier = Modifier.align(if (mine) Alignment.CenterEnd else Alignment.CenterStart).alpha(dx.value / max))
            Row(Modifier.align(if (mine) Alignment.CenterEnd else Alignment.CenterStart)
                .offset { IntOffset((if (mine) -dx.value else dx.value).roundToInt(), 0) }
                .widthIn(max = 290.dp)
                .clip(RoundedCornerShape(18.dp, 18.dp, if (mine) 5.dp else 18.dp, if (mine) 18.dp else 5.dp))
                .background(bg)
                .then(m.pin?.let { p -> Modifier.clickable(role = Role.Button) { Usage.tap(if (go) "meet_up_from_chat" else "message_place"); onPin(m, p) }.heightIn(min = 48.dp).then(if (go) Modifier.testTag("meet_up_in_chat") else Modifier) }
                    ?: event?.let { Modifier.clickable(role = Role.Button) { Usage.tap("event_message"); openEvent(it.slug) }.heightIn(min = 48.dp).testTag("event_message") } ?: Modifier)
                .padding(horizontal = 14.dp, vertical = 10.dp)
                .semantics(mergeDescendants = true) { contentDescription = listOfNotNull(said, event?.let { sp.texts.seeTheEvent }, sp.texts.takeMeThere.takeIf { go }, time, receipt?.let { QuickMessages.receiptWord(it, sp) }).joinToString(", ") }, verticalAlignment = Alignment.CenterVertically) {
                if (m.pin != null) { Icon(Icons.Filled.Place, null, Modifier.size(20.dp), tint = fg); Spacer(Modifier.width(8.dp)) }
                if (event != null) { Icon(Icons.Filled.Event, null, Modifier.size(20.dp), tint = fg); Spacer(Modifier.width(8.dp)) }
                Column(Modifier.weight(1f, fill = false)) {
                    Text(said, color = fg, fontFamily = PistioType.Body, fontWeight = FontWeight.Bold, fontSize = 16.sp, lineHeight = 21.sp)
                    if (event != null) Text(sp.texts.seeTheEvent, color = fg, fontFamily = PistioType.Body, fontWeight = FontWeight.ExtraBold, fontSize = 14.sp, lineHeight = 18.sp,
                        textDecoration = TextDecoration.Underline)
                    if (go) Text(sp.texts.takeMeThere, color = Color.White, fontFamily = PistioType.Body, fontWeight = FontWeight.ExtraBold, fontSize = 16.sp, lineHeight = 21.sp,
                        modifier = Modifier.padding(top = 8.dp, bottom = 2.dp).clip(RoundedCornerShape(20.dp)).background(if (mine) Brand.Night else Brand.Blue).padding(horizontal = 18.dp, vertical = 9.dp))
                }
                if (receipt != null) Checkmarks(receipt, help, Modifier.align(Alignment.Bottom).padding(start = 8.dp))
            }
        }
        if (mine) QuickMessages.stateLine(m, sp)?.let {
            Text(it, color = if (m.isFailed) FailedInk else Muted, fontFamily = PistioType.Body, fontWeight = FontWeight.SemiBold,
                fontSize = 12.sp, textAlign = TextAlign.End, modifier = Modifier.padding(top = 3.dp))
        }
    }
}

/** One checkmark: sent. Two: delivered. Two in blue (white on "Need help"): read. Always as wide as two, so the bubble keeps its size. */
@Composable
private fun Checkmarks(r: Receipt, onSignal: Boolean, modifier: Modifier) {
    val color by animateColorAsState(if (r != Receipt.READ) Brand.Night else if (onSignal) Color.White else Brand.Blue, label = "read")
    val k = LocalDensity.current.fontScale.coerceIn(1f, 1.5f)
    // Faded as one, or the two would show darker where they cross.
    Canvas(modifier.size(18.dp * k, 12.dp * k).alpha(if (r == Receipt.READ) 1f else 0.6f).testTag("receipt_${r.name.lowercase()}")) {
        val u = size.width / 18f
        val line = Stroke(2f * u, cap = StrokeCap.Round, join = StrokeJoin.Round)
        drawPath(Path().apply { moveTo(6.5f * u, 6.8f * u); lineTo(9.8f * u, 10f * u); lineTo(16.8f * u, 2f * u) }, color, style = line)
        if (r != Receipt.SENT) drawPath(Path().apply { moveTo(1.2f * u, 6.8f * u); lineTo(4.5f * u, 10f * u); lineTo(11.5f * u, 2f * u) }, color, style = line)
    }
}

/** Signal, darkened enough to read as small text on the light card. */
private val FailedInk: Color @Composable get() = Look.failed

@Composable
internal fun Tiles(list: List<QuickSuggestion>, onSend: (QuickSuggestion) -> Unit) {
    val rows = if (LocalDensity.current.fontScale > BIG_TEXT) list.indices.map { listOf(it) } else FriendCard.tileRows(list.map { it.label })
    rows.forEach { row ->
        Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            row.map { list[it] }.forEach { q ->
                QuickTile(q, Modifier.weight(1f).fillMaxHeight().testTag("quick_suggestion")) { onSend(q) }
            }
        }
    }
}

@Composable
internal fun QuickTile(q: QuickSuggestion, modifier: Modifier, onClick: () -> Unit) = Tile(null, icon(q.code), q.label, q.isReply, modifier, onClick)

private fun icon(c: QuickCode): ImageVector = when (c) {
    QuickCode.YOU_OK, QuickCode.IM_OK -> Icons.Filled.SentimentSatisfied
    QuickCode.LUNCH, QuickCode.HAD_LUNCH -> Icons.Filled.Restaurant
    QuickCode.APRES -> Icons.Filled.SportsBar
    QuickCode.ETA, QuickCode.ETA_MIN, QuickCode.NOT_YET, QuickCode.ON_LIFT -> Icons.Filled.AccessTime
    QuickCode.ON_MY_WAY, QuickCode.GO_AHEAD -> Icons.AutoMirrored.Filled.ArrowForward
    QuickCode.MEET_AT, QuickCode.HERE -> Icons.Filled.Place
    QuickCode.WAIT_FOR_ME, QuickCode.ILL_WAIT -> Icons.Filled.PanTool
    QuickCode.WHERE, QuickCode.WHICH_LIFT -> Icons.Filled.Search
    QuickCode.NEED_HELP -> Icons.Filled.PriorityHigh
    QuickCode.NOT_NOW -> Icons.Filled.Close
    QuickCode.YES, QuickCode.OK, QuickCode.OK_WAITING, QuickCode.SEE_YOU -> Icons.Filled.Check
    QuickCode.TEXT -> Icons.Filled.Edit
}

/** "Add friend", then "Request sent" with a tick (or "Accept friend request" when they asked first). */
@Composable
private fun AddFriend(bond: Bond, note: String?, sp: Speech, onClick: () -> Unit) {
    val haptic = LocalHapticFeedback.current
    val sent = bond == Bond.ASKED
    val label = when (bond) { Bond.ASKED -> FriendCard.requestSent(sp); Bond.THEY_ASKED -> FriendCard.acceptRequest(sp); else -> FriendCard.addFriend(sp) }
    Column(Modifier.padding(top = 16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(if (sent) SentNavy else Brand.Teal)
            .then(if (sent) Modifier else Modifier.clickable(role = Role.Button) { Usage.tap("friend_card_add"); haptic.performHapticFeedback(HapticFeedbackType.LongPress); onClick() })
            .testTag("add_friend").heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
            Icon(if (sent) Icons.Filled.Check else Icons.Filled.PersonAdd, null, Modifier.size(24.dp), tint = if (sent) Color.White else Brand.Night)
            Text(label, color = if (sent) Color.White else Brand.Night, fontFamily = PistioType.Body, fontWeight = FontWeight.ExtraBold, fontSize = 17.sp,
                lineHeight = 21.sp, modifier = Modifier.padding(start = 10.dp))
        }
        note?.let { Text(it, color = Color.White, fontFamily = PistioType.Body, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, lineHeight = 17.sp) }
    }
}

private val SentNavy = Color(0xFF22376B)

/** One tap sends it: icon square and words. Replies to their question are teal. */
@Composable
internal fun Tile(control: String?, icon: ImageVector, label: String, reply: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val haptic = LocalHapticFeedback.current
    val taps = remember { MutableInteractionSource() }
    val pressed by taps.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) 0.95f else 1f, label = "tile")
    // A thin line of shade under the tile, drawn so it doesn't change the size.
    val shade = Line
    Row(modifier.scale(scale).drawBehind {
        drawRoundRect(shade, topLeft = Offset(0f, 2.dp.toPx()), size = size, cornerRadius = androidx.compose.ui.geometry.CornerRadius(20.dp.toPx()))
    }.clip(RoundedCornerShape(20.dp)).background(if (reply) Brand.Teal else Look.card)
        .clickable(taps, LocalIndication.current, role = Role.Button) { control?.let { Usage.tap(it) }; haptic.performHapticFeedback(HapticFeedbackType.LongPress); onClick() }
        .heightIn(min = 64.dp).padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(32.dp).background(if (reply) Brand.Night else Look.iconBox, RoundedCornerShape(10.dp)), contentAlignment = Alignment.Center) {
            Icon(icon, null, Modifier.size(20.dp), tint = if (reply) Brand.Teal else Look.icon)
        }
        Text(label, color = if (reply) Brand.Night else Look.ink, fontFamily = PistioType.Body, fontWeight = FontWeight.ExtraBold,
            fontSize = if (label.split(' ').maxOf { it.length } > 13) 13.sp else 15.sp, lineHeight = 18.sp, modifier = Modifier.padding(start = 8.dp))
    }
}

/** "Write your own", open: a box (up to [QuickMessages.MAX_TEXT] characters) and a send button. */
@Composable
internal fun WriteBox(placeholder: String, sp: Speech, onSendText: (String) -> Boolean, onDone: () -> Unit) {
    var draft by rememberSaveable { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    val haptic = LocalHapticFeedback.current
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    val send = { if (onSendText(draft)) { haptic.performHapticFeedback(HapticFeedbackType.LongPress); draft = ""; onDone() } }
    val ready = draft.isNotBlank()
    Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).background(Look.card, RoundedCornerShape(20.dp)).border(2.dp, Look.link, RoundedCornerShape(20.dp))
        .padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        val style = TextStyle(color = Look.ink, fontFamily = PistioType.Body, fontWeight = FontWeight.SemiBold, fontSize = 16.sp, lineHeight = 21.sp)
        BasicTextField(draft, { draft = QuickMessages.limit(it) },
            Modifier.weight(1f).focusRequester(focus).testTag("message_box").semantics { contentDescription = placeholder },
            textStyle = style, cursorBrush = SolidColor(Look.link), maxLines = 5,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Send),
            keyboardActions = KeyboardActions(onSend = { if (ready) send() }),
            decorationBox = { field ->
                Box { if (draft.isEmpty()) Text(placeholder, style = style, color = Muted); field() }
            })
        Box(Modifier.padding(start = 8.dp).size(48.dp).clip(RoundedCornerShape(16.dp)).background(if (ready) Brand.Blue else Line)
            .clickable(enabled = ready, role = Role.Button) { Usage.tap("typed_message_send"); send() }.testTag("send_message").semantics { contentDescription = FriendCard.send(sp) },
            contentAlignment = Alignment.Center) {
            Icon(Icons.AutoMirrored.Filled.ArrowForward, null, Modifier.size(24.dp), tint = if (ready) Color.White else Muted)
        }
    }
}

@Composable
private fun WayButton(control: String, icon: ImageVector, label: String, detail: String?, primary: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val taps = remember { MutableInteractionSource() }
    val pressed by taps.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) 0.95f else 1f, label = "way")
    val fg = if (primary) Color.White else Look.link
    Row(modifier.scale(scale).clip(RoundedCornerShape(20.dp)).background(if (primary) Brand.Blue else Look.card)
        .border(2.dp, Look.link, RoundedCornerShape(20.dp)).clickable(taps, LocalIndication.current, role = Role.Button) { Usage.tap(control); onClick() }
        .heightIn(min = 72.dp).padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, Modifier.size(24.dp), tint = fg)
        Column(Modifier.padding(start = 8.dp)) {
            Text(label, color = fg, fontFamily = PistioType.Body, fontWeight = FontWeight.ExtraBold, fontSize = 15.sp, lineHeight = 18.sp)
            detail?.let { Text(it, color = fg, fontFamily = PistioType.Body, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, lineHeight = 17.sp) }
        }
    }
}
