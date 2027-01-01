package app.pistio.android.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DownhillSkiing
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.pistio.android.Usage
import app.pistio.core.Coordinate
import app.pistio.core.i18n.Speech
import app.pistio.core.social.Bond
import app.pistio.core.social.FriendCard
import app.pistio.core.social.FriendsSkiing
import app.pistio.core.social.GroupChat
import app.pistio.core.social.GroupLine
import app.pistio.core.social.GroupMember
import app.pistio.core.social.GroupPerson
import app.pistio.core.social.QuickMessage
import app.pistio.core.social.QuickMessages
import app.pistio.core.social.QuickSuggestion

private val Soft: Color @Composable get() = Look.muted
private val Rule: Color @Composable get() = Look.line
private val HeaderTile = Color(0xFF22376B)
private val AwayRing = Color(0xFF8E9BB5)
/** Signal, dark enough for white numbers on it. */
private val BadgeRed = Color(0xFFD3260C)
private val NewInk: Color @Composable get() = Look.pair(Color(0xFFC9230A), Color(0xFFFF8A73))

/** How many messages I haven't seen: white on red, up to "99+". */
@Composable
fun RedBadge(n: Int, sp: Speech, modifier: Modifier = Modifier, size: Dp = 22.dp, grows: Boolean = true) {
    // In the tab bar it keeps its size, or it would cover the icon.
    val grow = if (grows) LocalDensity.current.fontScale.coerceIn(1f, 1.5f) else 1f
    Box(modifier.heightIn(min = size * grow).widthIn(min = size * grow).background(BadgeRed, CircleShape).padding(horizontal = 6.dp)
        .clearAndSetSemantics { contentDescription = GroupChat.unread(n, sp) }.testTag("unread"), contentAlignment = Alignment.Center) {
        Text(GroupChat.badge(n), color = Color.White, fontFamily = PistioType.Body, fontWeight = FontWeight.ExtraBold,
            fontSize = (13 * grow / LocalDensity.current.fontScale).sp, lineHeight = (16 * grow / LocalDensity.current.fontScale).sp, maxLines = 1)
    }
}

/** Everything the group's chat shows (worked out in [GroupChatScreen], so this file only draws). */
data class GroupChatState(
    val name: String,
    /** "4 of 5 here now". */
    val here: String,
    val people: List<GroupPerson>,
    val lines: List<GroupLine>,
    val suggestions: List<QuickSuggestion>,
    /** Unread messages in my other chats: on the back button. */
    val elsewhere: Int = 0,
    /** The map isn't showing this group: "Show group on map". */
    val canShow: Boolean = false,
    /** The messages that are a meet-up still going: "Take me there" on them. */
    val goNow: Set<String> = emptySet(),
)

/** A person's photo: who, how big, and the ring round it. */
typealias PersonPhoto = @Composable (GroupMember, Int, Color?) -> Unit

/**
 * A group's chat (approved mockup, Dec 22): who's here on top, what everyone wrote, one-tap messages as tiles and
 * "Write your own".
 */
@Composable
fun GroupChatView(
    s: GroupChatState, sp: Speech, time: (Double) -> String, photo: PersonPhoto,
    writing: Boolean, setWriting: (Boolean) -> Unit, canWrite: () -> Boolean,
    onSend: (QuickSuggestion) -> Unit, onSendText: (String) -> Boolean, onPin: (QuickMessage, Coordinate) -> Unit,
    onPerson: (String) -> Unit, onMembers: () -> Unit, onShow: () -> Unit, onBack: () -> Unit, modifier: Modifier = Modifier,
) {
    BoxWithConstraints(modifier.fillMaxSize().background(Look.page)) {
        // Little room (big text, the smallest phones, the keyboard): people scroll away with the messages, and the tiles
        // are one row that scrolls sideways, so there's always a conversation to read. Big text would cut that row's
        // words: then the two likeliest answers, whole, and the others behind "More replies".
        val big = LocalDensity.current.fontScale > BIG_TEXT
        val tight = big || maxHeight < 640.dp // a 640 dp phone, whichever way it goes back (gestures leave 616)
        val most = maxHeight * 0.5f
        var more by rememberSaveable { mutableStateOf(false) }
        val scroll = rememberScrollState()
        LaunchedEffect(s.lines.lastOrNull()?.message?.id, writing, scroll.maxValue) { scroll.scrollTo(scroll.maxValue) }
        val top: @Composable ColumnScope.() -> Unit = {
            People(s.people, photo, onPerson)
            if (s.canShow) HeaderButton("group_on_map", Icons.Filled.DownhillSkiing, GroupChat.showOnMap(sp), Modifier.testTag("show_group"), onShow)
        }
        Column(Modifier.fillMaxSize()) {
            ChatHeader(s.name, s.here, s.elsewhere, sp, onBack, trailing = {
                Box(Modifier.size(48.dp).clip(RoundedCornerShape(16.dp)).background(HeaderTile).clickable(role = Role.Button, onClick = { Usage.tap("group_members"); onMembers() })
                    .testTag("group_members").semantics { contentDescription = GroupChat.membersButton(sp) }, contentAlignment = Alignment.Center) {
                    Icon(Icons.Filled.Groups, null, Modifier.size(26.dp), tint = Color.White)
                }
            }) { if (!tight) top() }
            Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(scroll)) {
                if (tight) Column(Modifier.padding(12.dp).clip(RoundedCornerShape(20.dp)).background(Brand.Night).padding(end = 8.dp, bottom = 12.dp), content = top)
                Lines(s.lines, s.goNow, sp, time, photo, onPerson, onPin)
            }
            Column(Modifier.padding(bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                val side = Modifier.padding(horizontal = 16.dp)
                if (s.lines.isNotEmpty()) Box(side.fillMaxWidth().height(2.dp).background(Rule, RoundedCornerShape(1.dp)))
                else Box(side) { FriendCardHeading(QuickMessages.sectionTitle(sp)) }
                val write = { if (canWrite()) setWriting(true) }
                if (writing) Box(side) { WriteBox(GroupChat.placeholder(sp), sp, onSendText) { setWriting(false) } }
                else if (big) Column(side.heightIn(max = most).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Tiles(if (more) s.suggestions else s.suggestions.take(GroupChat.LIKELIEST)) { more = false; onSend(it) }
                    // Side by side they'd split words ("replie/s").
                    if (s.suggestions.size > GroupChat.LIKELIEST) Tile("more_replies", if (more) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                        if (more) GroupChat.fewerReplies(sp) else GroupChat.moreReplies(sp), false,
                        Modifier.fillMaxWidth().testTag("more_replies")) { more = !more }
                    Tile("write_your_own", Icons.Filled.Edit, FriendCard.writeYourOwn(sp), false, Modifier.fillMaxWidth().testTag("write_your_own"), write)
                }
                else if (tight) Row(Modifier.horizontalScroll(rememberScrollState()).then(side).height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    s.suggestions.forEach { q -> QuickTile(q, Modifier.fillMaxHeight().testTag("quick_suggestion")) { onSend(q) } }
                    Tile("write_your_own", Icons.Filled.Edit, FriendCard.writeYourOwn(sp), false, Modifier.fillMaxHeight().testTag("write_your_own"), write)
                } else Column(side, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Tiles(s.suggestions, onSend)
                    Tile("write_your_own", Icons.Filled.Edit, FriendCard.writeYourOwn(sp), false, Modifier.fillMaxWidth().testTag("write_your_own"), write)
                }
            }
        }
    }
}

/** Night header with a rounded bottom: back (with my other unread messages on it), the group's name, a teal line. */
@Composable
private fun ChatHeader(name: String, line: String?, elsewhere: Int, sp: Speech, onBack: () -> Unit, trailing: @Composable RowScope.() -> Unit = {},
                       content: @Composable ColumnScope.() -> Unit = {}) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(bottomStart = 28.dp, bottomEnd = 28.dp)).background(Brand.Night).statusBarsPadding()
        .padding(start = 4.dp, end = 12.dp, top = 8.dp, bottom = 14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.clip(RoundedCornerShape(24.dp)).clickable(role = Role.Button, onClick = { Usage.tap("group_chat_back"); onBack() }).testTag("back").heightIn(min = 48.dp).padding(horizontal = 11.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, sp.texts.back, Modifier.size(26.dp), tint = Color.White)
                if (elsewhere > 0) RedBadge(elsewhere, sp, Modifier.padding(start = 6.dp))
            }
            Column(Modifier.weight(1f).padding(end = 10.dp)) {
                // Long names start smaller, and big text grows this only a little: the messages need the room.
                val grown = LocalDensity.current.fontScale
                val size = (if (name.length > 20) 22f else 28f) * minOf(grown, 1.25f) / grown
                FitText(name.uppercase(), color = Color.White, fontFamily = PistioType.Display, fontSize = size.sp, style = TextStyle(lineHeight = (size * 1.15f).sp),
                    maxLines = 4, minScale = 0.6f, modifier = Modifier.semantics { heading() })
                line?.let { Text(it, color = Brand.Teal, fontFamily = PistioType.Body, fontWeight = FontWeight.ExtraBold, fontSize = 13.sp, lineHeight = 17.sp,
                    modifier = Modifier.testTag("here_now")) }
            }
            trailing()
        }
        content()
    }
}

@Composable
private fun HeaderButton(control: String, icon: ImageVector, label: String, modifier: Modifier, onClick: () -> Unit) {
    Row(modifier.padding(start = 8.dp, top = 12.dp).fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(HeaderTile)
        .clickable(role = Role.Button) { Usage.tap(control); onClick() }.heightIn(min = 48.dp).padding(horizontal = 14.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, Modifier.size(24.dp), tint = Brand.Teal)
        Text(label, Modifier.padding(start = 8.dp), color = Color.White, fontFamily = PistioType.Body, fontWeight = FontWeight.ExtraBold, fontSize = 15.sp, lineHeight = 19.sp)
    }
}

/** The others, those here first. Up to four fill the width; more scroll sideways, the next one peeking in. */
@Composable
private fun People(people: List<GroupPerson>, photo: PersonPhoto, onPerson: (String) -> Unit) {
    if (people.isEmpty()) return
    val fit = if (LocalDensity.current.fontScale > BIG_TEXT) 2 else 4
    BoxWithConstraints(Modifier.padding(start = 8.dp, top = 12.dp).fillMaxWidth()) {
        val w = if (people.size <= fit) maxWidth / people.size.coerceIn(fit - 1, fit) else maxWidth / (fit + 0.4f)
        Row(if (people.size > fit) Modifier.horizontalScroll(rememberScrollState()) else Modifier.fillMaxWidth(),
            horizontalArrangement = if (people.size > fit) Arrangement.Start else Arrangement.SpaceAround) {
            people.forEach { p ->
                Column(Modifier.width(w).clip(RoundedCornerShape(16.dp)).clickable(role = Role.Button) { Usage.tap("group_person"); onPerson(p.member.id) }.testTag("group_person").padding(horizontal = 3.dp),
                    horizontalAlignment = Alignment.CenterHorizontally) {
                    photo(p.member, 48, if (p.here) Brand.Teal else AwayRing)
                    FitText(FriendsSkiing.firstName(p.member.name), color = Color.White, fontFamily = PistioType.Body, fontWeight = FontWeight.ExtraBold, fontSize = 13.sp,
                        style = TextStyle(lineHeight = 16.sp), textAlign = TextAlign.Center, maxLines = 2, minScale = 0.6f, modifier = Modifier.padding(top = 4.dp))
                    p.place?.let { FitText(it, color = OnNight, fontFamily = PistioType.Body, fontWeight = FontWeight.SemiBold, fontSize = 12.sp,
                        style = TextStyle(lineHeight = 15.sp), textAlign = TextAlign.Center, maxLines = 3, minScale = 0.7f) }
                }
            }
        }
    }
}

@Composable
private fun Lines(lines: List<GroupLine>, goNow: Set<String>, sp: Speech, time: (Double) -> String, photo: PersonPhoto, onPerson: (String) -> Unit,
                  onPin: (QuickMessage, Coordinate) -> Unit) {
    var all by rememberSaveable { mutableStateOf(false) }
    // Everything new is always there, however much it is.
    val shown = maxOf(GroupChat.SHOWN, lines.size - lines.indexOfFirst { it.freshAbove != null }.let { if (it < 0) lines.size else it })
    Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 14.dp).testTag("conversation")) {
        if (!all && lines.size > shown) Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            Text(FriendCard.earlier(sp), color = Look.link, fontFamily = PistioType.Body, fontWeight = FontWeight.Bold, fontSize = 13.sp,
                modifier = Modifier.clip(RoundedCornerShape(24.dp)).clickable(role = Role.Button) { Usage.tap("earlier_messages"); all = true }.heightIn(min = 48.dp).padding(horizontal = 16.dp, vertical = 14.dp))
        }
        (if (all) lines else lines.takeLast(shown)).forEachIndexed { i, l ->
            key(l.message.id) {
                l.freshAbove?.let { NewLine(GroupChat.freshLine(it, sp)) }
                Column(Modifier.padding(top = if (i == 0 || l.freshAbove != null) 0.dp else if (l.showName) 14.dp else if (l.mine) 6.dp else 3.dp)) {
                    if (l.showName) Text(l.name, color = Soft, fontFamily = PistioType.Body, fontWeight = FontWeight.ExtraBold, fontSize = 13.sp, lineHeight = 17.sp,
                        modifier = Modifier.padding(start = 42.dp, bottom = 3.dp))
                    if (l.mine) Bubble(l.message, true, sp, time(l.message.at), onPin, go = l.message.id in goNow)
                    else Row(verticalAlignment = Alignment.Bottom) {
                        // The last of their messages in a row has their photo; the target is bigger than it looks.
                        if (l.showPhoto) Box(Modifier.width(40.dp).heightIn(min = 40.dp)
                            .clickable(role = Role.Button, onClickLabel = l.name) { Usage.tap("message_photo"); onPerson(l.message.fromId) }.testTag("message_photo"), contentAlignment = Alignment.BottomStart) {
                            photo(l.person, 32, null)
                        } else Spacer(Modifier.width(40.dp))
                        Box(Modifier.weight(1f)) { Bubble(l.message, false, sp, time(l.message.at), onPin, go = l.message.id in goNow) }
                    }
                }
            }
        }
    }
}

@Composable
private fun NewLine(text: String) = Row(Modifier.padding(top = 14.dp, bottom = 8.dp).testTag("new_line"), verticalAlignment = Alignment.CenterVertically) {
    Box(Modifier.weight(1f).height(2.dp).background(NewInk, RoundedCornerShape(1.dp)))
    Text(text, color = NewInk, fontFamily = PistioType.Body, fontWeight = FontWeight.ExtraBold, fontSize = 13.sp, modifier = Modifier.padding(horizontal = 10.dp))
    Box(Modifier.weight(1f).height(2.dp).background(NewInk, RoundedCornerShape(1.dp)))
}

// The members page.

data class MemberLine(
    val member: GroupMember,
    val me: Boolean,
    /** "You made the group", "Red 77", "Not here"… */
    val detail: String?,
    val here: Boolean,
    val bond: Bond,
    /** I made the group: I can take them out. */
    val canRemove: Boolean,
)

data class GroupMembersState(val name: String, val onMap: Boolean, val members: List<MemberLine>, val owner: Boolean, val hasLink: Boolean)

/** What can be done on the members page. */
class GroupMembersActions(
    val back: () -> Unit, val setOnMap: (Boolean) -> Unit, val meetUp: () -> Unit, val showOnMap: () -> Unit, val addFriends: () -> Unit, val shareLink: () -> Unit,
    val open: (String) -> Unit, val befriend: (String) -> Unit, val remove: (GroupMember) -> Unit,
    val rename: () -> Unit, val newLink: () -> Unit, val linkOff: () -> Unit, val leave: () -> Unit,
)

@Composable
fun GroupMembersView(s: GroupMembersState, sp: Speech, photo: PersonPhoto, on: GroupMembersActions, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxSize().background(Look.page)) {
        ChatHeader(s.name, null, 0, sp, on.back)
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            RowCard {
                Row(Modifier.fillMaxWidth().clickable(role = Role.Switch) { Usage.tap("group_on_map", mapOf("on" to !s.onMap)); on.setOnMap(!s.onMap) }.heightIn(min = 64.dp).padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    RowTitle(GroupChat.skiWithGroup(sp), Modifier.weight(1f).padding(end = 12.dp))
                    Switch(s.onMap, { Usage.tap("group_on_map", mapOf("on" to it)); on.setOnMap(it) }, Modifier.testTag("ski_with_group"), colors = SwitchDefaults.colors(checkedTrackColor = Brand.Teal, checkedThumbColor = Brand.Night))
                }
            }
            val one = LocalDensity.current.fontScale > BIG_TEXT
            val actions = listOf(Triple(Icons.Filled.Place, GroupChat.meetUp(sp), { Usage.tap("meet_up"); on.meetUp() }), Triple(Icons.Filled.Map, FriendCard.showOnMap(sp), { Usage.tap("group_show_on_map"); on.showOnMap() }),
                Triple(Icons.Filled.PersonAdd, GroupChat.addFriends(sp), { Usage.tap("group_add_friends"); on.addFriends() }), Triple(Icons.Filled.Share, GroupChat.shareLink(sp), { Usage.tap("group_share"); on.shareLink() }))
            val rows = if (one) actions.indices.map { listOf(it) } else FriendCard.tileRows(actions.map { it.second })
            rows.forEach { row ->
                Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    row.map { actions[it] }.forEach { (icon, label, tap) -> Tile(null, icon, label, false, Modifier.weight(1f).fillMaxHeight(), tap) }
                }
            }
            Spacer(Modifier.height(2.dp))
            FriendCardHeading(GroupChat.members(s.members.size, sp))
            RowCard {
                s.members.forEachIndexed { i, m ->
                    if (i > 0) RowLine()
                    MemberRow(m, sp, photo, on)
                }
            }
            if (s.owner) RowCard {
                Plain("group_rename", sp.texts.rename, Look.ink, on.rename)
                RowLine()
                Plain("group_new_link", sp.texts.aNewLinkTheOldOne, Look.ink, on.newLink)
                if (s.hasLink) { RowLine(); Plain("group_link_off", sp.texts.turnOffTheLink, NewInk, on.linkOff) }
            }
            Text(GroupChat.leave(sp), color = NewInk, fontFamily = PistioType.Body, fontWeight = FontWeight.ExtraBold, fontSize = 15.sp,
                modifier = Modifier.align(Alignment.CenterHorizontally).clip(RoundedCornerShape(24.dp)).clickable(role = Role.Button, onClick = { Usage.tap("group_leave"); on.leave() })
                    .heightIn(min = 48.dp).padding(horizontal = 16.dp, vertical = 14.dp))
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MemberRow(m: MemberLine, sp: Speech, photo: PersonPhoto, on: GroupMembersActions) {
    Row(Modifier.fillMaxWidth().then(if (m.me) Modifier else Modifier.clickable(role = Role.Button) { Usage.tap("group_member"); on.open(m.member.id) }).testTag("group_member")
        .heightIn(min = 64.dp).padding(start = 12.dp, end = if (m.canRemove) 4.dp else 12.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        photo(m.member, 44, if (m.here) Brand.Teal else AwayRing)
        // "Add friend" goes under a long name instead of squeezing it.
        FlowRow(Modifier.weight(1f).padding(start = 12.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalArrangement = Arrangement.Center) {
            Column(Modifier.padding(end = 8.dp).align(Alignment.CenterVertically)) {
                RowTitle(if (m.me) GroupChat.you(sp) else m.member.name)
                m.detail?.let { RowDetail(it, false, lines = 4) }
            }
            when {
                m.me || m.bond == Bond.FRIENDS -> {}
                m.bond == Bond.ASKED -> Text(FriendCard.requestSent(sp), color = Soft, fontFamily = PistioType.Body, fontWeight = FontWeight.Bold, fontSize = 14.sp,
                    modifier = Modifier.align(Alignment.CenterVertically).padding(vertical = 8.dp))
                else -> Box(Modifier.align(Alignment.CenterVertically).clip(RoundedCornerShape(24.dp)).background(Look.soft)
                    .clickable(role = Role.Button) { Usage.tap("member_add"); on.befriend(m.member.id) }.testTag("member_add").heightIn(min = 48.dp).padding(horizontal = 14.dp),
                    contentAlignment = Alignment.Center) {
                    Text(if (m.bond == Bond.THEY_ASKED) sp.texts.accept else FriendCard.addFriend(sp), color = Look.ink, fontFamily = PistioType.Body,
                        fontWeight = FontWeight.ExtraBold, fontSize = 14.sp, modifier = Modifier.padding(vertical = 8.dp))
                }
            }
        }
        if (m.canRemove) Box(Modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Button) { Usage.tap("member_remove"); on.remove(m.member) }
            .semantics { contentDescription = sp.texts.removeWithName(m.member.name) }, contentAlignment = Alignment.Center) {
            Icon(Icons.Filled.Close, null, Modifier.size(20.dp), tint = Soft)
        }
    }
}

@Composable
private fun Plain(control: String, text: String, color: Color, onClick: () -> Unit) = Box(Modifier.fillMaxWidth().clickable(role = Role.Button) { Usage.tap(control); onClick() }.heightIn(min = 56.dp)
    .padding(horizontal = 16.dp, vertical = 10.dp), contentAlignment = Alignment.CenterStart) {
    Text(text, color = color, fontFamily = PistioType.Body, fontWeight = FontWeight.Bold, fontSize = 15.sp, lineHeight = 19.sp)
}

// Rows on the Friends screen.

/** White rounded card that holds rows, with a thin line of shade under it. */
@Composable
fun RowCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) =
    Box(modifier.fillMaxWidth().background(Rule, RoundedCornerShape(20.dp)).padding(bottom = 2.dp)) {
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(Look.card), content = content)
    }

@Composable
fun RowLine() = Box(Modifier.fillMaxWidth().height(1.dp).background(Rule))

@Composable
private fun RowTitle(text: String, modifier: Modifier = Modifier) = FitText(text.breaksAtHyphens(), modifier, color = Look.ink, fontFamily = PistioType.Body,
    fontWeight = FontWeight.ExtraBold, fontSize = 16.sp, style = TextStyle(lineHeight = 20.sp), maxLines = 6)

/** Under the name; bold while it's a message I haven't seen. A long message ends in "…": the whole one is a tap away. */
@Composable
private fun RowDetail(text: String, unread: Boolean, lines: Int = 2) = Text(text.breaksAtHyphens(), color = if (unread) Look.ink else Soft, fontFamily = PistioType.Body,
    fontWeight = if (unread) FontWeight.ExtraBold else FontWeight.SemiBold, fontSize = 14.sp, lineHeight = 18.sp, maxLines = lines, overflow = TextOverflow.Ellipsis,
    modifier = Modifier.padding(top = 2.dp))

/** A group in Friends: two of its people, its name, the last message and how many I haven't seen. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun GroupRow(name: String, faces: List<GroupMember>, onMap: Boolean, detail: String?, unread: Int, sp: Speech, photo: PersonPhoto, onOpen: () -> Unit) {
    ChatRow("group_row", unread, sp, Modifier.testTag("group_row"), onOpen, {
        Box(Modifier.size(56.dp, 50.dp)) {
            faces.getOrNull(0)?.let { photo(it, 32, null) }
            faces.getOrNull(1)?.let { Box(Modifier.align(Alignment.BottomEnd).background(Look.card, CircleShape).padding(2.dp)) { photo(it, 30, null) } }
        }
    }) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            RowTitle(name)
            if (onMap) Text(GroupChat.onTheMap(sp), color = Look.ink, fontFamily = PistioType.Body, fontWeight = FontWeight.ExtraBold, fontSize = 12.sp, lineHeight = 16.sp,
                modifier = Modifier.background(Look.soft, RoundedCornerShape(10.dp)).padding(horizontal = 8.dp, vertical = 2.dp))
        }
        detail?.let { RowDetail(it, unread > 0) }
    }
}

/** A friend in Friends: photo with a teal ring while live, then their unseen message or where they are. */
@Composable
fun FriendRow(who: GroupMember, live: Boolean, detail: String?, unread: Int, sp: Speech, photo: PersonPhoto, onOpen: () -> Unit) {
    ChatRow("friend_row", unread, sp, Modifier.testTag("friend_row"), onOpen, { photo(who, 48, if (live) Brand.Teal else AwayRing) }) {
        RowTitle(who.name)
        detail?.let { RowDetail(it, unread > 0) }
    }
}

@Composable
private fun ChatRow(control: String, unread: Int, sp: Speech, modifier: Modifier, onOpen: () -> Unit, picture: @Composable () -> Unit, words: @Composable ColumnScope.() -> Unit) {
    val taps = remember { MutableInteractionSource() }
    val pressed by taps.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) 0.98f else 1f, label = "row")
    Row(modifier.fillMaxWidth().scale(scale).clickable(taps, LocalIndication.current, role = Role.Button) { Usage.tap(control); onOpen() }.heightIn(min = 72.dp)
        .padding(start = 12.dp, end = 14.dp, top = 10.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        picture()
        Column(Modifier.weight(1f).padding(start = 12.dp, end = 8.dp), content = words)
        if (unread > 0) RedBadge(unread, sp, size = 26.dp)
    }
}
