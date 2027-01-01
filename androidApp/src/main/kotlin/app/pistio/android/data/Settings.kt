package app.pistio.android.data

import android.content.Context
import app.pistio.android.Usage
import app.pistio.core.account.SignOut
import app.pistio.core.routing.RoutePreferences
import app.pistio.core.routing.SkierProfile
import app.pistio.core.routing.SlopeChoice
import app.pistio.core.routing.Sport
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.UUID

enum class Ability(val profile: SkierProfile, val prefs: RoutePreferences) {
    BEGINNER(SkierProfile.BEGINNER, RoutePreferences.BEGINNER),
    INTERMEDIATE(SkierProfile.INTERMEDIATE, RoutePreferences.INTERMEDIATE),
    ADVANCED(SkierProfile.ADVANCED, RoutePreferences.ADVANCED);

    val label: String get() = when (this) {
        BEGINNER -> texts.beginner
        INTERMEDIATE -> texts.intermediate
        ADVANCED -> texts.advanced
    }
    val blurb: String get() = when (this) {
        BEGINNER -> texts.blueSlopesNoBlacksReds
        INTERMEDIATE -> texts.bluesAndRedsBlacksOnly
        ADVANCED -> texts.anyColourTheQuickestWay
    }
}

data class SettingsState(
    val displayName: String = "Me",
    val ability: Ability = Ability.INTERMEDIATE,
    /** Skis or snowboard; null until they say. */
    val sport: Sport? = null,
    /** On by default: the point is finding your friends. Shared only while recording. */
    val shareLiveLocation: Boolean = true,
    /** "Count my pace in the median": off until the skier turns it on. */
    val sharePace: Boolean = false,
    /** "Share my lift waits". */
    val contributeTraces: Boolean = true,
    /** "Find new slopes from my ski days": stretches skied off the map are sent (NewSlopes). */
    val shareNewSlopes: Boolean = true,
    /** They know that these are sent: said once, before the first one goes. */
    val newSlopesTold: Boolean = false,
    /** They know what Pistio's team can see of theirs: said once, to whoever had Pistio before the privacy page said it. */
    val staffAccessTold: Boolean = true,
    val lastResortId: String? = null,
    /** Spoken turn-by-turn guidance while following a route. */
    val voiceGuidance: Boolean = true,
    /** "system" (follow the phone), or a language's tag ("en", "ro", "it"…). */
    val language: String = "system",
    /** Remind me to start (and finish) recording when I'm at a ski area. Needs "Allow all the time" location. */
    val skiDayReminders: Boolean = true,
    /** Start the ski day by itself on the first lift (with Undo), pause and stop by itself. Needs "Allow all the time". */
    val autoStartDay: Boolean = true,
    /** A notification when a friend at the same ski area starts skiing (kept on the server too). */
    val notifyFriendDays: Boolean = true,
    /** "Avoid black slopes", "prefer red over black": per colour, used for every new itinerary. */
    val routePrefs: RoutePreferences = RoutePreferences.INTERMEDIATE,
    /** Onboarding's "How do you ski?" answered (or skipped). */
    val askedLevel: Boolean = false,
    /** "Skis or snowboard?" answered (or skipped): with the level, or once on its own for whoever had Pistio before it. */
    val askedSport: Boolean = false,
    /** The name friends see was confirmed (onboarding, or once on the first open after build 29). */
    val nameConfirmed: Boolean = false,
    /** Agreed to the rules for typed messages (asked once, before the first one). */
    val messageRulesAgreed: Boolean = false,
) {
    /** The skier routes are planned for: the level's speed, the skier's own colours. */
    val profile: SkierProfile get() = routePrefs.applyTo(ability.profile)

    /** A level comes with sensible colours (a beginner avoids blacks); they can be changed after. */
    fun withLevel(a: Ability) = copy(ability = a, routePrefs = a.prefs.on(sport))

    /** Skis or snowboard decides the greens, unless they chose those themselves. */
    fun withSport(to: Sport) = copy(sport = to, routePrefs = routePrefs.changed(ability.prefs, sport, to))

    /** Language tag for speech: the chosen one, or the phone's. */
    fun languageTag(): String = if (language == "system") java.util.Locale.getDefault().toLanguageTag() else language
}

/** User preferences backed by SharedPreferences, exposed as a StateFlow. */
class Settings(context: Context) {
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    /** Device id, used only until the user signs in with Google. */
    val deviceId: String = prefs.getString("userId", null) ?: UUID.randomUUID().toString().also {
        prefs.edit().putString("userId", it).apply()
    }

    /** Lifts and slopes to go round today ([app.pistio.core.voice.VoiceWishes]). */
    var avoidedToday: String?
        get() = prefs.getString("avoidedToday", null)
        set(v) = prefs.edit().putString("avoidedToday", v).apply()

    private val _state = MutableStateFlow(
        SettingsState(
            displayName = prefs.getString("displayName", "Me") ?: "Me",
            ability = runCatching { Ability.valueOf(prefs.getString("ability", "")!!) }.getOrDefault(Ability.INTERMEDIATE),
            sport = runCatching { Sport.valueOf(prefs.getString("sport", "")!!) }.getOrNull(),
            shareLiveLocation = prefs.getBoolean("shareLiveLocation", true),
            sharePace = prefs.getBoolean("sharePace", false),
            contributeTraces = prefs.getBoolean("contributeTraces", true),
            // Whoever turned off "Help improve the map with my tracks" said no to this too.
            shareNewSlopes = prefs.getBoolean("shareNewSlopes", prefs.getBoolean("contributeTraces", true)),
            newSlopesTold = prefs.getBoolean("newSlopesTold", false),
            // A new install has the page as it is now; the first answered question saves that.
            staffAccessTold = prefs.getBoolean("staffAccessTold", !prefs.getBoolean("askedLevel", prefs.contains("ability"))),
            lastResortId = prefs.getString("lastResort", null),
            voiceGuidance = prefs.getBoolean("voiceGuidance", true),
            language = prefs.getString("language", "system") ?: "system",
            skiDayReminders = prefs.getBoolean("skiDayReminders", true),
            autoStartDay = prefs.getBoolean("autoStartDay", true),
            notifyFriendDays = prefs.getBoolean("notifyFriendDays", true),
        ).let { st ->
            fun choice(k: String, d: SlopeChoice) = runCatching { SlopeChoice.valueOf(prefs.getString(k, "")!!) }.getOrDefault(d)
            val base = st.ability.prefs.on(st.sport)
            st.copy(
                routePrefs = RoutePreferences(choice("prefGreen", base.green), choice("prefBlue", base.blue), choice("prefRed", base.red), choice("prefBlack", base.black)),
                askedLevel = prefs.getBoolean("askedLevel", prefs.contains("ability")),
                askedSport = prefs.getBoolean("askedSport", false),
                nameConfirmed = prefs.getBoolean("nameConfirmed", false),
                messageRulesAgreed = prefs.getBoolean("messageRulesAgreed", false),
            )
        },
    )
    val state: StateFlow<SettingsState> = _state.asStateFlow()
    val current: SettingsState get() = _state.value

    /** [accountId] is on this phone: someone else's name goes, and theirs is asked for (the name step). */
    fun nameFor(accountId: String) {
        if (!SignOut.keepsName(prefs.getString("nameOwner", null), accountId)) update { it.copy(displayName = "Me", nameConfirmed = false) }
        nameIsOf(accountId)
    }

    /** The name set here is this account's. */
    fun nameIsOf(accountId: String) = prefs.edit().putString("nameOwner", accountId).apply()

    /** Every setting changed, by hand or not, except the name (its text is theirs). */
    private fun logChanges(old: SettingsState, new: SettingsState) {
        fun values(s: SettingsState) = listOf("ability" to s.ability.name.lowercase(), "sport" to (s.sport?.name?.lowercase() ?: "none"), "askedSport" to s.askedSport, "shareLiveLocation" to s.shareLiveLocation, "sharePace" to s.sharePace,
            "contributeTraces" to s.contributeTraces, "shareNewSlopes" to s.shareNewSlopes, "newSlopesTold" to s.newSlopesTold, "staffAccessTold" to s.staffAccessTold, "voiceGuidance" to s.voiceGuidance,
            "language" to s.language, "skiDayReminders" to s.skiDayReminders, "autoStartDay" to s.autoStartDay, "notifyFriendDays" to s.notifyFriendDays,
            "prefGreen" to s.routePrefs.green.name, "prefBlue" to s.routePrefs.blue.name, "prefRed" to s.routePrefs.red.name, "prefBlack" to s.routePrefs.black.name,
            "askedLevel" to s.askedLevel, "nameConfirmed" to s.nameConfirmed, "messageRulesAgreed" to s.messageRulesAgreed)
        values(old).zip(values(new)).forEach { (a, b) -> if (a != b) Usage.setting(b.first, b.second) }
    }

    fun update(change: (SettingsState) -> SettingsState) {
        val old = _state.value
        val s = change(old)
        _state.value = s
        logChanges(old, s)
        prefs.edit()
            .putString("displayName", s.displayName)
            .putString("ability", s.ability.name)
            .putString("sport", s.sport?.name)
            .putBoolean("askedSport", s.askedSport)
            .putBoolean("shareLiveLocation", s.shareLiveLocation)
            .putBoolean("sharePace", s.sharePace)
            .putBoolean("contributeTraces", s.contributeTraces)
            .putBoolean("shareNewSlopes", s.shareNewSlopes)
            .putBoolean("newSlopesTold", s.newSlopesTold)
            .putBoolean("staffAccessTold", s.staffAccessTold)
            .putString("lastResort", s.lastResortId)
            .putBoolean("voiceGuidance", s.voiceGuidance)
            .putString("language", s.language)
            .putBoolean("skiDayReminders", s.skiDayReminders)
            .putBoolean("autoStartDay", s.autoStartDay)
            .putBoolean("notifyFriendDays", s.notifyFriendDays)
            .putString("prefGreen", s.routePrefs.green.name)
            .putString("prefBlue", s.routePrefs.blue.name)
            .putString("prefRed", s.routePrefs.red.name)
            .putString("prefBlack", s.routePrefs.black.name)
            .putBoolean("askedLevel", s.askedLevel)
            .putBoolean("nameConfirmed", s.nameConfirmed)
            .putBoolean("messageRulesAgreed", s.messageRulesAgreed)
            .apply()
    }
}
