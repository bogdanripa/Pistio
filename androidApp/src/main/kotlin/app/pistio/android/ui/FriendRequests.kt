package app.pistio.android.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.pistio.android.AppViewModel
import app.pistio.core.i18n.Speech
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
                Button(onClick = { vm.social.answer(ask, true, lang) },
                    colors = ButtonDefaults.buttonColors(containerColor = Brand.Teal, contentColor = Brand.Navy)) {
                    Text(FriendRequestPrompt.accept(lang), fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = { vm.social.putOff.value = putOff + ask.id }) { Text(FriendRequestPrompt.later(lang)) }
                    TextButton(onClick = { vm.social.answer(ask, false, lang) }) { Text(FriendRequestPrompt.decline(lang)) }
                }
            },
        )
    } else if (note != null) {
        AlertDialog(onDismissRequest = { vm.social.requestNote.value = null }, text = { Text(note.orEmpty()) },
            confirmButton = { TextButton(onClick = { vm.social.requestNote.value = null }) { Text("OK") } })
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
        Card(onClick = { vm.tab.value = app.pistio.android.Tab.FRIENDS; vm.social.acceptedSeen(shown) },
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
            colors = CardDefaults.cardColors(containerColor = Brand.Navy)) {
            Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                PersonAvatar(name, shown.to?.picture, 40, Brand.Teal, 2)
                Column(Modifier.weight(1f)) {
                    Text(FriendRequestPrompt.acceptedTitle(name, lang), color = androidx.compose.ui.graphics.Color.White, fontWeight = FontWeight.Bold)
                    Text(FriendRequestPrompt.acceptedMessage(lang), color = androidx.compose.ui.graphics.Color.White.copy(alpha = 0.8f),
                        style = MaterialTheme.typography.bodySmall, maxLines = 2)
                }
                IconButton(onClick = { vm.social.acceptedSeen(shown) }) {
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
                Button(onClick = { vm.social.answer(r, true, lang) },
                    colors = ButtonDefaults.buttonColors(containerColor = Brand.Teal, contentColor = Brand.Navy)) { Text(FriendRequestPrompt.accept(lang)) }
                IconButton(onClick = { vm.social.answer(r, false, lang) }) { Icon(Icons.Filled.Close, FriendRequestPrompt.decline(lang)) }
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
            TextButton(onClick = { vm.social.cancel(r) }) { Text(FriendRequestPrompt.cancel(lang)) }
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

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Scaffold(topBar = {
            TopAppBar(title = { Text(sp.t("Find a friend", "Găsește un prieten")) },
                navigationIcon = { IconButton(onClick = onDismiss) { Icon(Icons.Filled.Close, sp.t("Close", "Închide")) } })
        }) { padding ->
            Column(Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), singleLine = true,
                    label = { Text(sp.t("Name or email", "Nume sau email")) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email))
                note?.let {
                    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Brand.Ice)) {
                        Text(it, Modifier.padding(12.dp), color = Brand.Navy)
                    }
                }
                if (email) {
                    Button(onClick = { send(null, query.trim(), query.trim()) }, enabled = !sending, modifier = Modifier.fillMaxWidth()) {
                        Text(sp.t("Send a friend request to ${query.trim()}", "Trimite o cerere de prietenie la ${query.trim()}"))
                    }
                    Text(sp.t("Only an exact match with the email they signed in with. If it isn't on Pistio, send them a link.",
                        "Doar dacă adresa e exact cea cu care s-a conectat. Dacă nu e pe Pistio, trimite-i un link."),
                        style = MaterialTheme.typography.bodySmall)
                }
                SectionTitle(sp.t("People you skied near", "Oameni lângă care ai schiat"))
                if (loading && people.isEmpty()) CircularProgressIndicator(Modifier.align(Alignment.CenterHorizontally))
                else if (people.isEmpty()) Text(sp.t("No one yet. People show up here after you've skied at the same ski area on the same day.",
                    "Încă nimeni. Apar aici oamenii care au schiat în aceeași zi în aceeași zonă ca tine."), style = MaterialTheme.typography.bodyMedium)
                people.forEach { p ->
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        PersonAvatar(p.name, p.picture, 40)
                        Text(p.name, Modifier.weight(1f), fontWeight = FontWeight.Medium)
                        if (p.requested || p.id in sentTo) Text(sp.t("Requested", "Cerere trimisă"), style = MaterialTheme.typography.bodySmall)
                        else Button(onClick = { send(p.id, null, p.name) }, enabled = !sending,
                            colors = ButtonDefaults.buttonColors(containerColor = Brand.Teal, contentColor = Brand.Navy)) { Text(sp.t("Add", "Adaugă")) }
                    }
                }
                Text(sp.t("From the last two weeks, by ski area and day. They see your request next time they open Pistio and choose whether to accept.",
                    "Din ultimele două săptămâni, după zona de schi și zi. Văd cererea ta când deschid Pistio și aleg dacă o acceptă."),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedButton(onClick = { onDismiss(); sendLink() }, modifier = Modifier.fillMaxWidth().padding(bottom = 16.dp)) {
                    Text(sp.t("Send an invite link instead", "Trimite un link de invitație"))
                }
            }
        }
    }
}
