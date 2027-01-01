package app.pistio.android.ui

import app.pistio.android.Usage
import app.pistio.android.data.texts
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.input.KeyboardCapitalization
import app.pistio.android.Diag
import app.pistio.core.account.DisplayName
import kotlinx.coroutines.launch
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.pistio.android.AppViewModel
import app.pistio.android.data.Ability
import app.pistio.core.routing.SlopeChoice
import app.pistio.core.routing.Sport
import androidx.compose.material.icons.filled.DownhillSkiing
import androidx.compose.material.icons.filled.Snowboarding
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics

/** Blue / red / black: Fine, Rather not, Avoid. Used in onboarding and Settings. */
@Composable
internal fun RoutePrefsRows(vm: AppViewModel) {
    val s by vm.settings.state.collectAsStateWithLifecycle()
    val p = s.routePrefs
    val sp = vm.container.speech()
    @Composable
    fun row(title: String, colour: Color, value: SlopeChoice, set: (SlopeChoice) -> Unit) {
        Column(Modifier.padding(vertical = 6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(12.dp).background(colour, CircleShape).border(1.dp, Look.badgeEdge, CircleShape)); Spacer(Modifier.width(8.dp))
                Text(title, color = Look.ink, style = MaterialTheme.typography.titleSmall)
            }
            // All three as tall as the tallest: with two lines in the middle one only, it stuck out of the row.
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(top = 4.dp).height(IntrinsicSize.Min)) {
                SlopeChoice.entries.forEachIndexed { i, c ->
                    // usage: logged as ui/setting
                    SegmentedButton(value == c, { set(c) }, SegmentedButtonDefaults.itemShape(i, SlopeChoice.entries.size), Modifier.fillMaxHeight(),
                        // The colour says which one; the check mark took the room of the words.
                        // Two lines at large text ("Rather / not"): on one line it shrank to half the size of its neighbours.
                        icon = {}) { FitText(c.label(sp), maxLines = 2, minScale = 0.4f, textAlign = androidx.compose.ui.text.style.TextAlign.Center) }
                }
            }
        }
    }
    row(app.pistio.core.i18n.SettingsWords.green(sp), Color(0xFF2E7D32), p.green) { c -> vm.settings.update { it.copy(routePrefs = it.routePrefs.copy(green = c)) } }
    row(app.pistio.core.i18n.SettingsWords.blue(sp), Color(0xFF1565C0), p.blue) { c -> vm.settings.update { it.copy(routePrefs = it.routePrefs.copy(blue = c)) } }
    row(app.pistio.core.i18n.SettingsWords.red(sp), Color(0xFFD32F2F), p.red) { c -> vm.settings.update { it.copy(routePrefs = it.routePrefs.copy(red = c)) } }
    row(app.pistio.core.i18n.SettingsWords.black(sp), Color.Black, p.black) { c -> vm.settings.update { it.copy(routePrefs = it.routePrefs.copy(black = c)) } }
}

/** Skis or snowboard, as two big tiles: side by side, one under the other at large text. */
@Composable
private fun SportTiles(chosen: Sport?, tall: Boolean = false, pick: (Sport) -> Unit) {
    val labels = texts
    @Composable
    fun tile(sport: Sport, modifier: Modifier) {
        val on = chosen == sport
        Row(modifier.background(if (on) Look.pick else Look.tile, RoundedCornerShape(16.dp))
            // usage: logged by the caller
            .clickable(role = Role.RadioButton) { pick(sport) }.semantics { selected = on }.testTag("sport_" + sport.name.lowercase())
            .heightIn(min = if (tall) 96.dp else 64.dp).padding(horizontal = 12.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally), verticalAlignment = Alignment.CenterVertically) {
            Icon(if (sport == Sport.SKI) Icons.Filled.DownhillSkiing else Icons.Filled.Snowboarding, null, Modifier.size(28.dp), tint = Look.ink)
            Box(Modifier.weight(1f, fill = false)) { FitText(sport.label(labels) + if (on) "  ✓" else "", style = MaterialTheme.typography.titleMedium, color = Look.ink) }
        }
    }
    if (LocalDensity.current.fontScale > 1.3f) Column(verticalArrangement = Arrangement.spacedBy(12.dp)) { Sport.entries.forEach { tile(it, Modifier.fillMaxWidth()) } }
    else Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) { Sport.entries.forEach { tile(it, Modifier.weight(1f)) } }
}

/** Whoever had Pistio before the question, once (never while a day is recording): one tap and it's gone. */
@Composable
internal fun SportScreen(vm: AppViewModel) {
    TrackScreen("sport", "existing_user")
    Column(Modifier.fillMaxSize().background(Look.paper).safeDrawingPadding().verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text(texts.sportQuestion, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold, color = Look.ink)
        Text(texts.sportWhy, color = Look.grey)
        SportTiles(null, tall = true) { to -> Usage.tap("sport", mapOf("sport" to to.name.lowercase())); vm.settings.update { it.withSport(to).copy(askedSport = true) } }
        TextButton({ Usage.tap("sport_skip"); vm.settings.update { it.copy(askedSport = true) } }, Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text(texts.skip, color = Look.grey) }
    }
}

/** First run, after sign-in: "How do you ski?", so Pistio never sends a beginner down a black. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun LevelScreen(vm: AppViewModel) {
    TrackScreen("onboarding_level")
    val s by vm.settings.state.collectAsStateWithLifecycle()
    val name = rememberNameField(vm)
    val checking by vm.container.checkingName.collectAsStateWithLifecycle()
    var country by remember { mutableStateOf<String?>(null) }
    // Green, blue, red, black one by one: the level sets them, few people change them here.
    var colours by remember { mutableStateOf(false) }
    val nameSpot = remember { BringIntoViewRequester() }
    val scope = rememberCoroutineScope()
    Column(Modifier.fillMaxSize().background(Look.paper).safeDrawingPadding()) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(24.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Text(texts.howDoYouSki, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold, color = Look.ink)
            Text(texts.pistioPicksRoutesYoullEnjoy, color = Look.grey)
            SportTiles(s.sport) { to -> Usage.tap("sport", mapOf("sport" to to.name.lowercase())); vm.settings.update { it.withSport(to) } }
            Ability.entries.forEach { a ->
                val on = s.ability == a
                Column(Modifier.fillMaxWidth().background(if (on) Look.pick else Look.tile, RoundedCornerShape(16.dp))
                    .clickable { Usage.tap("level", mapOf("level" to a.name)); vm.settings.update { it.withLevel(a) } }.padding(16.dp)) {
                    Text(a.label + if (on) "  ✓" else "", style = MaterialTheme.typography.titleMedium, color = Look.ink)
                    Text(a.blurb, style = MaterialTheme.typography.bodyMedium, color = Look.grey)
                }
            }
            Column(Modifier.bringIntoViewRequester(nameSpot), verticalArrangement = Arrangement.spacedBy(14.dp)) { NameField(vm, name) }
            WhereDoYouLive(vm, country) { country = it }
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("slope_colours")
                .clickable(onClickLabel = texts.showMoreOrLess, role = Role.Button) { Usage.tap("slope_colours", mapOf("open" to !colours)); colours = !colours },
                verticalAlignment = Alignment.CenterVertically) {
                Text(texts.slopesOnMyRoutesTitle, style = MaterialTheme.typography.titleMedium, color = Look.ink, modifier = Modifier.weight(1f))
                Icon(if (colours) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown, null, tint = Look.ink)
            }
            if (colours) RoutePrefsRows(vm)
            TextButton({ Usage.tap("onboarding_skip"); name.save(vm); vm.settings.update { it.copy(askedLevel = true, askedSport = true) } }, Modifier.fillMaxWidth(), enabled = !checking) { Text(texts.skip, color = Look.grey) }
        }
        // Always in sight: at the end of the page, people picked a level over and over and never found the way on.
        HorizontalDivider()
        Button({
            Usage.tap("onboarding_done", mapOf("country" to (country != null), "sport" to (s.sport?.name?.lowercase() ?: "none")))
            if (name.save(vm)) {
                country?.let { vm.container.events.liveIn(it, "onboarding") }
                vm.settings.update { it.copy(askedLevel = true, askedSport = true) }
            } else {
                // Not greyed out for a missing name: it shows what's missing, which may be off the screen.
                name.asked = true
                scope.launch { nameSpot.bringIntoView() }
            }
        }, Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 12.dp).heightIn(min = 50.dp),
            enabled = !checking,
            colors = Look.blueButton()) { Text(texts.done) }
    }
}


/** The name being confirmed: suggested from sign-in ("Bogdan R."), cleaned with the shared [DisplayName] rules. */
internal class NameFieldState(val suggestion: String, initial: String) {
    var text by mutableStateOf(initial)
    /** Done was pressed without a usable name: an empty field is marked too. */
    var asked by mutableStateOf(false)
    val problem: DisplayName.Problem? get() = DisplayName.problem(text)

    /** Saves it as the display name (Settings, then PUT /api/me). False when it isn't a usable name. */
    fun save(vm: AppViewModel): Boolean {
        if (problem != null) return false
        val clean = DisplayName.clean(text)
        vm.settings.update { it.copy(displayName = clean, nameConfirmed = true) }
        Diag.log("onboarding", "name_confirmed", mapOf("edited" to (clean != suggestion), "suggested" to suggestion.isNotEmpty()))
        val c = vm.container
        c.scope.launch {
            if (c.server.hasSession) runCatching { c.server.setName(clean) }
                .onFailure { Diag.log("onboarding", "name_save_failed", mapOf("error" to it.javaClass.simpleName), "error") }
        }
        return true
    }
}

@Composable
internal fun rememberNameField(vm: AppViewModel): NameFieldState {
    val account by vm.account.account.collectAsStateWithLifecycle()
    val settings by vm.settings.state.collectAsStateWithLifecycle()
    val field = remember {
        val suggestion = DisplayName.suggest(account?.name)
        val current = vm.settings.current.displayName.takeIf { it != "Me" && DisplayName.problem(it) == null }
        NameFieldState(suggestion, current ?: suggestion)
    }
    // The name the account already has arrived after this screen opened.
    LaunchedEffect(settings.displayName) {
        if (settings.nameConfirmed && field.text == field.suggestion) field.text = settings.displayName
    }
    return field
}

/** "Your name" · "Friends see this name". */
@Composable
internal fun NameField(vm: AppViewModel, state: NameFieldState) {
    val sp = vm.container.speech()
    Text(sp.texts.yourName, style = MaterialTheme.typography.titleMedium, color = Look.ink)
    OutlinedTextField(state.text, { state.text = it.take(DisplayName.MAX + 10) }, Modifier.fillMaxWidth(), singleLine = true,
        isError = (state.asked || state.text.isNotBlank()) && state.problem != null,
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words),
        supportingText = {
            Text(when (state.problem) {
                null -> sp.texts.friendsSeeThisName
                DisplayName.Problem.TOO_SHORT -> sp.texts.atLeast2Letters
                DisplayName.Problem.NOT_A_NAME -> sp.texts.justYourNameNoEmail
            })
        })
}

/** Existing users, once (never while a day is recording): confirm the name friends see. */
@Composable
internal fun ConfirmNameScreen(vm: AppViewModel) {
    TrackScreen("confirm_name", "existing_user")
    val sp = vm.container.speech()
    val name = rememberNameField(vm)
    val checking by vm.container.checkingName.collectAsStateWithLifecycle()
    Column(Modifier.fillMaxSize().background(Look.paper).safeDrawingPadding().verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text(sp.texts.itIsThisYourName, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold, color = Look.ink)
        Text(sp.texts.itsHowFriendsFindYou, color = Look.grey)
        NameField(vm, name)
        Button({ Usage.tap("confirm_name_done"); name.save(vm) }, Modifier.fillMaxWidth().height(50.dp), enabled = name.problem == null && !checking,
            colors = Look.blueButton()) { Text(sp.texts.continueLabel) }
    }
}
