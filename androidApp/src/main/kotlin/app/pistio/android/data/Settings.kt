package app.pistio.android.data

import android.content.Context
import app.pistio.core.routing.RoutePreferences
import app.pistio.core.routing.SkierProfile
import app.pistio.core.routing.SlopeChoice
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Calendar
import java.util.UUID

enum class Ability(private val en: String, private val ro: String, val profile: SkierProfile, val prefs: RoutePreferences,
                   private val blurbEn: String, private val blurbRo: String) {
    BEGINNER("Beginner", "Începător", SkierProfile.BEGINNER, RoutePreferences.BEGINNER,
        "Blue slopes. No blacks, reds only if there's no other way.", "Pârtii albastre. Fără negre, iar roșii doar dacă nu e altă cale."),
    INTERMEDIATE("Intermediate", "Mediu", SkierProfile.INTERMEDIATE, RoutePreferences.INTERMEDIATE,
        "Blues and reds. Blacks only when they save a lot of time.", "Albastre și roșii. Negre doar când scapi mult mai repede."),
    ADVANCED("Advanced", "Avansat", SkierProfile.ADVANCED, RoutePreferences.ADVANCED,
        "Any colour. The quickest way.", "Orice culoare. Drumul cel mai rapid.");

    val label: String get() = tr(en, ro)
    val blurb: String get() = tr(blurbEn, blurbRo)
}

data class SettingsState(
    val displayName: String = "Me",
    val ability: Ability = Ability.INTERMEDIATE,
    /** On by default: the point is finding your friends. Shared only while recording. */
    val shareLiveLocation: Boolean = true,
    /** Separate opt-in for de-identified traces used in map discovery. */
    val contributeTraces: Boolean = true,
    val liftsCloseHour: Int = 16,
    val lastResortId: String? = null,
    /** Spoken turn-by-turn guidance while following a route. */
    val voiceGuidance: Boolean = true,
    /** "system" (follow the phone), "en" or "ro". */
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
    /** The name friends see was confirmed (onboarding, or once on the first open after build 29). */
    val nameConfirmed: Boolean = false,
    /** Agreed to the rules for typed messages (asked once, before the first one). */
    val messageRulesAgreed: Boolean = false,
) {
    /** The skier routes are planned for: the level's speed, the skier's own colours. */
    val profile: SkierProfile get() = routePrefs.applyTo(ability.profile)

    /** A level comes with sensible colours (a beginner avoids blacks); they can be changed after. */
    fun withLevel(a: Ability) = copy(ability = a, routePrefs = a.prefs)

    /** Language tag for speech: the chosen one, or the phone's. */
    fun languageTag(): String = if (language == "system") java.util.Locale.getDefault().toLanguageTag() else language

    /** Epoch seconds of today's lift closing time. */
    fun liftsCloseToday(): Double {
        val c = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, liftsCloseHour); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0)
        }
        return c.timeInMillis / 1000.0
    }
}

/** User preferences backed by SharedPreferences, exposed as a StateFlow. */
class Settings(context: Context) {
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    /** Device id, used only until the user signs in with Google. */
    val deviceId: String = prefs.getString("userId", null) ?: UUID.randomUUID().toString().also {
        prefs.edit().putString("userId", it).apply()
    }

    private val _state = MutableStateFlow(
        SettingsState(
            displayName = prefs.getString("displayName", "Me") ?: "Me",
            ability = runCatching { Ability.valueOf(prefs.getString("ability", "")!!) }.getOrDefault(Ability.INTERMEDIATE),
            shareLiveLocation = prefs.getBoolean("shareLiveLocation", true),
            contributeTraces = prefs.getBoolean("contributeTraces", true),
            liftsCloseHour = prefs.getInt("liftsCloseHour", 16),
            lastResortId = prefs.getString("lastResort", null),
            voiceGuidance = prefs.getBoolean("voiceGuidance", true),
            language = prefs.getString("language", "system") ?: "system",
            skiDayReminders = prefs.getBoolean("skiDayReminders", true),
            autoStartDay = prefs.getBoolean("autoStartDay", true),
            notifyFriendDays = prefs.getBoolean("notifyFriendDays", true),
        ).let { st ->
            fun choice(k: String, d: SlopeChoice) = runCatching { SlopeChoice.valueOf(prefs.getString(k, "")!!) }.getOrDefault(d)
            val base = st.ability.prefs
            st.copy(
                routePrefs = RoutePreferences(choice("prefBlue", base.blue), choice("prefRed", base.red), choice("prefBlack", base.black)),
                askedLevel = prefs.getBoolean("askedLevel", prefs.contains("ability")),
                nameConfirmed = prefs.getBoolean("nameConfirmed", false),
                messageRulesAgreed = prefs.getBoolean("messageRulesAgreed", false),
            )
        },
    )
    val state: StateFlow<SettingsState> = _state.asStateFlow()
    val current: SettingsState get() = _state.value

    fun update(change: (SettingsState) -> SettingsState) {
        val s = change(_state.value)
        _state.value = s
        prefs.edit()
            .putString("displayName", s.displayName)
            .putString("ability", s.ability.name)
            .putBoolean("shareLiveLocation", s.shareLiveLocation)
            .putBoolean("contributeTraces", s.contributeTraces)
            .putInt("liftsCloseHour", s.liftsCloseHour)
            .putString("lastResort", s.lastResortId)
            .putBoolean("voiceGuidance", s.voiceGuidance)
            .putString("language", s.language)
            .putBoolean("skiDayReminders", s.skiDayReminders)
            .putBoolean("autoStartDay", s.autoStartDay)
            .putBoolean("notifyFriendDays", s.notifyFriendDays)
            .putString("prefBlue", s.routePrefs.blue.name)
            .putString("prefRed", s.routePrefs.red.name)
            .putString("prefBlack", s.routePrefs.black.name)
            .putBoolean("askedLevel", s.askedLevel)
            .putBoolean("nameConfirmed", s.nameConfirmed)
            .putBoolean("messageRulesAgreed", s.messageRulesAgreed)
            .apply()
    }
}
