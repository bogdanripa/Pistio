package app.pistio.core.activity

import app.pistio.core.i18n.Texts

/** A setting of the phone that keeps a ski day from being recorded. The skier is told, with a notification that opens that setting. */
enum class RecordingProblem(val key: String) {
    /** Android: Battery Saver turns the GPS down as soon as the screen is off. */
    BATTERY_SAVER("battery_saver"),
    /** The phone's location is off for every app. */
    LOCATION_OFF("location_off"),
    /** Pistio may not use the location (any more). */
    LOCATION_REFUSED("location_refused"),
    /** Only a rough location (a few km): no use for a track. */
    LOCATION_ROUGH("location_rough");

    fun title(t: Texts): String = if (this == BATTERY_SAVER) t.batterySaverTitle else t.recordingEndedTitle
    fun text(t: Texts): String = when (this) {
        BATTERY_SAVER -> t.batterySaverText
        LOCATION_OFF -> t.recordingLocationOffText
        LOCATION_REFUSED -> t.recordingLocationRefusedText
        LOCATION_ROUGH -> t.recordingLocationRoughText
    }
}

/** Each problem is told once a day (Bogdan, 29 Dec 2026), also when the app was started again in between. [saved]: what [save] was last given. */
class ProblemNotices(saved: String?, private val save: (String) -> Unit) {
    private var day = saved?.substringBefore('|') ?: ""
    private val told = saved?.substringAfter('|', "")?.split(',')?.filter { it.isNotEmpty() }?.toMutableSet() ?: mutableSetOf()

    fun wasTold(p: RecordingProblem, today: String): Boolean = day == today && p.key in told

    fun told(p: RecordingProblem, today: String) {
        if (day != today) { day = today; told.clear() }
        told += p.key
        save("$day|${told.joinToString(",")}")
    }
}
