package app.pistio.android.ui

import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.pistio.android.AppViewModel
import app.pistio.android.Usage
import app.pistio.core.i18n.Speech
import app.pistio.core.social.FriendCard
import app.pistio.core.social.FriendRequestPrompt
import app.pistio.core.social.NearbyPerson
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * "Bogdan wants to be your friend" → Accept / Decline, whenever Pistio comes to the front with a request
 * waiting (not only from the notification). Not while skiing: on a recording day it waits for a stop.
 */
@Composable
fun FriendRequestDialog(vm: AppViewModel) {
    val requests by vm.social.requests.collectAsStateWithLifecycle()
    val putOff by vm.social.putOff.collectAsStateWithLifecycle()
    val rec by vm.tracker.state.collectAsStateWithLifecycle()
    val welcome by vm.social.welcome.collectAsStateWithLifecycle()
    val note by vm.social.requestNote.collectAsStateWithLifecycle()
    val sp = vm.container.speech()
    val lang = sp.lang
    val ask = if (welcome != null) null else FriendRequestPrompt.next(requests, putOff, rec.isRecording, rec.isPaused, rec.state)
    if (ask != null) {
        val name = ask.from?.name.orEmpty()
        AlertDialog(
            onDismissRequest = { vm.social.putOff.value = putOff + ask.id },
            icon = { PersonAvatar(name, ask.from?.picture, 56) },
            title = { Text(FriendRequestPrompt.title(name, lang)) },
            text = { Text(FriendRequestPrompt.message(name, lang)) },
            confirmButton = {
                Button(onClick = { Usage.tap("request_accept", mapOf("from" to "prompt")); vm.social.answer(ask, true, lang) },
                    colors = ButtonDefaults.buttonColors(containerColor = Brand.Teal, contentColor = Brand.Navy)) {
                    Text(FriendRequestPrompt.accept(lang), fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = { Usage.tap("request_later", mapOf("from" to "prompt")); vm.social.putOff.value = putOff + ask.id }) { Text(FriendRequestPrompt.later(lang)) }
                    TextButton(onClick = { Usage.tap("request_decline", mapOf("from" to "prompt")); vm.social.answer(ask, false, lang) }) { Text(FriendRequestPrompt.decline(lang)) }
                }
            },
        )
    } else if (note != null) {
        AlertDialog(onDismissRequest = { vm.social.requestNote.value = null }, text = { Text(note.orEmpty()) },
            confirmButton = { TextButton(onClick = { Usage.tap("request_note_ok"); vm.social.requestNote.value = null }) { Text("OK") } })
    }
}

/**
 * "Sergiu accepted your friend request": a banner across the top, once (the push may never have arrived),
 * held while mid-run. Tap opens Friends; it goes away by itself after 8 s.
 */
@Composable
fun AcceptedBanner(vm: AppViewModel, modifier: Modifier = Modifier) {
    val requests by vm.social.requests.collectAsStateWithLifecycle()
    val putOff by vm.social.putOff.collectAsStateWithLifecycle()
    val rec by vm.tracker.state.collectAsStateWithLifecycle()
    val welcome by vm.social.welcome.collectAsStateWithLifecycle()
    val note by vm.social.requestNote.collectAsStateWithLifecycle()
    val lang = vm.container.speech().lang
    val asking = FriendRequestPrompt.next(requests, putOff, rec.isRecording, rec.isPaused, rec.state) != null
    val r = if (welcome != null || note != null || asking) null else FriendRequestPrompt.nextAccepted(requests, rec.isRecording, rec.isPaused, rec.state)
    androidx.compose.animation.AnimatedVisibility(r != null, modifier,
        enter = androidx.compose.animation.slideInVertically() + androidx.compose.animation.fadeIn(),
        exit = androidx.compose.animation.fadeOut()) {
        val shown = r ?: return@AnimatedVisibility
        val name = shown.to?.name.orEmpty()
        LaunchedEffect(shown.id) {
            if (app.pistio.android.data.FakeRequests.on()) return@LaunchedEffect
            delay(8000); vm.social.acceptedSeen(shown)
        }
        Card(onClick = { Usage.tap("accepted_banner"); vm.tab.value = app.pistio.android.Tab.FRIENDS; vm.social.acceptedSeen(shown) },
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
            colors = CardDefaults.cardColors(containerColor = Brand.Navy)) {
            Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                PersonAvatar(name, shown.to?.picture, 40, Brand.Teal, 2)
                Column(Modifier.weight(1f)) {
                    Text(FriendRequestPrompt.acceptedTitle(name, lang), color = androidx.compose.ui.graphics.Color.White, fontWeight = FontWeight.Bold)
                    Text(FriendRequestPrompt.acceptedMessage(lang), color = androidx.compose.ui.graphics.Color.White.copy(alpha = 0.8f),
                        style = MaterialTheme.typography.bodySmall, maxLines = 2)
                }
                IconButton(onClick = { Usage.tap("accepted_banner_close"); vm.social.acceptedSeen(shown) }) {
                    Icon(Icons.Filled.Close, "OK", tint = androidx.compose.ui.graphics.Color.White.copy(alpha = 0.8f))
                }
            }
        }
    }
}

/** "Filip and Daniel are skiing at Madonna di Campiglio" (when no push reached me): once, not mid-run; tap for the map. */
@Composable
fun FriendDayBanner(vm: AppViewModel, modifier: Modifier = Modifier) {
    val requests by vm.social.requests.collectAsStateWithLifecycle()
    val putOff by vm.social.putOff.collectAsStateWithLifecycle()
    val seen by vm.social.seenFriendDays.collectAsStateWithLifecycle()
    val rec by vm.tracker.state.collectAsStateWithLifecycle()
    val welcome by vm.social.welcome.collectAsStateWithLifecycle()
    val note by vm.social.requestNote.collectAsStateWithLifecycle()
    val lang = vm.container.speech().lang
    val busy = welcome != null || note != null ||
        FriendRequestPrompt.next(requests, putOff, rec.isRecording, rec.isPaused, rec.state) != null ||
        FriendRequestPrompt.nextAccepted(requests, rec.isRecording, rec.isPaused, rec.state) != null
    val starts = if (busy) emptyList() else app.pistio.core.social.FriendDayStart.toShow(requests, seen, rec.isRecording, rec.isPaused, rec.state)
    androidx.compose.animation.AnimatedVisibility(starts.isNotEmpty(), modifier,
        enter = androidx.compose.animation.slideInVertically() + androidx.compose.animation.fadeIn(),
        exit = androidx.compose.animation.fadeOut()) {
        if (starts.isEmpty()) return@AnimatedVisibility
        LaunchedEffect(starts.joinToString { it.id }) {
            if (app.pistio.android.data.FakeRequests.on()) return@LaunchedEffect
            delay(8000); vm.social.friendDaysSeen(starts)
        }
        Card(onClick = { Usage.tap("friend_day_banner"); vm.tab.value = app.pistio.android.Tab.SKI; vm.social.friendDaysSeen(starts) },
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
            colors = CardDefaults.cardColors(containerColor = Brand.Navy)) {
            Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy((-12).dp)) {
                    starts.map { it.name }.distinct().take(2).forEach { PersonAvatar(it, null, 36, Brand.Teal, 2) }
                }
                Column(Modifier.weight(1f)) {
                    Text(app.pistio.core.social.FriendDayStart.title(starts, lang), color = androidx.compose.ui.graphics.Color.White,
                        fontWeight = FontWeight.Bold, maxLines = 2)
                    Text(app.pistio.core.social.FriendDayStart.message(lang), color = androidx.compose.ui.graphics.Color.White.copy(alpha = 0.8f),
                        style = MaterialTheme.typography.bodySmall)
                }
                IconButton(onClick = { Usage.tap("friend_day_banner_close"); vm.social.friendDaysSeen(starts) }) {
                    Icon(Icons.Filled.Close, "OK", tint = androidx.compose.ui.graphics.Color.White.copy(alpha = 0.8f))
                }
            }
        }
    }
}

/** Friends tab: requests I got (Accept / Decline) and the ones I sent ("Waiting for Sergiu" · Cancel). */
@Composable
fun FriendRequestsSection(vm: AppViewModel, sp: Speech) {
    val requests by vm.social.requests.collectAsStateWithLifecycle()
    if (requests.isEmpty) return
    val lang = sp.lang
    SectionTitle(FriendRequestPrompt.sectionTitle(lang))
    requests.incoming.forEach { r ->
        val name = r.from?.name.orEmpty()
        Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Brand.Ice)) {
            Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                PersonAvatar(name, r.from?.picture, 40)
                Text(FriendRequestPrompt.title(name, lang), Modifier.weight(1f), fontWeight = FontWeight.Medium, color = Brand.Navy)
                Button(onClick = { Usage.tap("request_accept", mapOf("from" to "list")); vm.social.answer(r, true, lang) },
                    colors = ButtonDefaults.buttonColors(containerColor = Brand.Teal, contentColor = Brand.Navy)) { Text(FriendRequestPrompt.accept(lang)) }
                IconButton(onClick = { Usage.tap("request_decline", mapOf("from" to "list")); vm.social.answer(r, false, lang) }) { Icon(Icons.Filled.Close, FriendRequestPrompt.decline(lang)) }
            }
        }
    }
    requests.outgoing.forEach { r ->
        val name = r.to?.name.orEmpty()
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            PersonAvatar(name, r.to?.picture, 40, androidx.compose.ui.graphics.Color.Gray, 2)
            Column(Modifier.weight(1f)) {
                Text(name, fontWeight = FontWeight.Medium)
                Text(FriendRequestPrompt.waiting(name, lang), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            TextButton(onClick = { Usage.tap("request_cancel"); vm.social.cancel(r) }) { Text(FriendRequestPrompt.cancel(lang)) }
        }
    }
}

/**
 * Find someone on Pistio: people you skied near lately (by name), or an exact sign-in email. No directory
 * of everyone; anyone else gets an invite link.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FindFriendDialog(vm: AppViewModel, sp: Speech, onDismiss: () -> Unit, sendLink: () -> Unit) {
    TrackScreen("find_friend")
    var query by remember { mutableStateOf("") }
    var people by remember { mutableStateOf<List<NearbyPerson>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var sending by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf<String?>(null) }
    var sentTo by remember { mutableStateOf(setOf<String>()) }
    val scope = rememberCoroutineScope()
    val email = FriendRequestPrompt.looksLikeEmail(query)
    val lang = sp.lang

    LaunchedEffect(if (email) "" else query) {
        if (query.isNotEmpty()) delay(300)
        loading = true
        people = runCatching { vm.container.server.nearbyPeople(if (email) "" else query.trim()) }.getOrDefault(emptyList())
        loading = false
    }

    fun send(toId: String?, mail: String?, typed: String) {
        sending = true
        scope.launch {
            val (ok, text) = vm.social.sendRequest(toId, mail, typed, lang)
            if (ok && toId != null) sentTo = sentTo + toId
            note = text
            sending = false
        }
    }

    FullScreenDialog(onDismissRequest = onDismiss) {
        Scaffold(topBar = {
            TopAppBar(title = { Text(sp.texts.findAFriend) },
                navigationIcon = { IconButton(onClick = { Usage.tap("find_friend_close"); onDismiss() }) { Icon(Icons.Filled.Close, sp.texts.close) } })
        }) { padding ->
            Column(Modifier.fillMaxSize().padding(padding).imePadding().padding(horizontal = 16.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), singleLine = true,
                    label = { Text(sp.texts.nameOrEmail) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email))
                note?.let {
                    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Brand.Ice)) {
                        Text(it, Modifier.padding(12.dp), color = Brand.Navy)
                    }
                }
                if (email) {
                    Button(onClick = { Usage.tap("find_friend_by_email"); send(null, query.trim(), query.trim()) }, enabled = !sending, modifier = Modifier.fillMaxWidth()) {
                        Text(sp.texts.sendAFriendRequestTo(query.trim()))
                    }
                    Text(sp.texts.onlyAnExactMatchWith,
                        style = MaterialTheme.typography.bodySmall)
                }
                SectionTitle(sp.texts.peopleYouSkiedNear)
                if (loading && people.isEmpty()) CircularProgressIndicator(Modifier.align(Alignment.CenterHorizontally))
                else if (people.isEmpty()) Text(sp.texts.noOneYetPeopleShow, style = MaterialTheme.typography.bodyMedium)
                people.forEach { p ->
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        PersonAvatar(p.name, p.picture, 40)
                        Text(p.name, Modifier.weight(1f), fontWeight = FontWeight.Medium)
                        if (p.requested || p.id in sentTo) Text(sp.texts.requested, style = MaterialTheme.typography.bodySmall)
                        else Button(onClick = { Usage.tap("find_friend_add"); send(p.id, null, p.name) }, enabled = !sending,
                            colors = ButtonDefaults.buttonColors(containerColor = Brand.Teal, contentColor = Brand.Navy)) { Text(sp.texts.add) }
                    }
                }
                Text(sp.texts.fromTheLastTwoWeeks,
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedButton(onClick = { Usage.tap("find_friend_send_link"); onDismiss(); sendLink() }, modifier = Modifier.fillMaxWidth().padding(bottom = 16.dp)) {
                    Text(sp.texts.sendAnInviteLinkInstead)
                }
            }
        }
    }
}

/** Friends tab, at the end: people I blocked, to unblock them. Not there when I blocked nobody. */
@Composable
fun BlockedSection(vm: AppViewModel, sp: Speech) {
    val blocked by vm.social.blocked.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var failed by remember { mutableStateOf(false) }
    if (blocked.isEmpty()) return
    FriendCardHeading(FriendCard.blockedTitle(sp))
    blocked.forEach { p ->
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("blocked_person"), verticalAlignment = Alignment.CenterVertically) {
            PersonAvatar(p.name, p.picture, 40, androidx.compose.ui.graphics.Color.Gray, 2)
            Text(p.name, Modifier.weight(1f).padding(start = 12.dp), fontWeight = FontWeight.Medium)
            TextButton(onClick = { Usage.tap("unblock"); scope.launch { failed = !vm.social.unblock(p) } }) { Text(FriendCard.unblock(sp)) }
        }
    }
    Text(if (failed) FriendCard.offline(sp) else FriendCard.unblockNote(sp), style = MaterialTheme.typography.bodySmall)
}
