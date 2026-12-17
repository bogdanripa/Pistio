package app.pistio.android.data

import android.content.Context
import app.pistio.core.routing.SkierProfile
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Calendar
import java.util.UUID

enum class Ability(val label: String, val profile: SkierProfile) {
    BEGINNER("Beginner", SkierProfile.BEGINNER),
    INTERMEDIATE("Intermediate", SkierProfile.INTERMEDIATE),
    ADVANCED("Advanced", SkierProfile.ADVANCED),
}

data class SettingsState(
    val displayName: String = "Me",
    val ability: Ability = Ability.INTERMEDIATE,
    /** On by default: the point is finding your friends. Shared only while recording. */
    val shareLiveLocation: Boolean = true,
    /** Separate opt-in for de-identified traces used in map discovery. */
    val contributeTraces: Boolean = true,
    val moderatorMode: Boolean = false,
    val liftsCloseHour: Int = 16,
    val lastResortId: String? = null,
    /** Spoken turn-by-turn guidance while following a route. */
    val voiceGuidance: Boolean = true,
    /** "system" (follow the phone), "en" or "ro". */
    val language: String = "system",
    /** Remind me to start (and finish) recording when I'm at a ski area. Needs "Allow all the time" location. */
    val skiDayReminders: Boolean = true,
) {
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
            moderatorMode = prefs.getBoolean("moderatorMode", false),
            liftsCloseHour = prefs.getInt("liftsCloseHour", 16),
            lastResortId = prefs.getString("lastResort", null),
            voiceGuidance = prefs.getBoolean("voiceGuidance", true),
            language = prefs.getString("language", "system") ?: "system",
            skiDayReminders = prefs.getBoolean("skiDayReminders", true),
        ),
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
            .putBoolean("moderatorMode", s.moderatorMode)
            .putInt("liftsCloseHour", s.liftsCloseHour)
            .putString("lastResort", s.lastResortId)
            .putBoolean("voiceGuidance", s.voiceGuidance)
            .putString("language", s.language)
            .putBoolean("skiDayReminders", s.skiDayReminders)
            .apply()
    }
}
