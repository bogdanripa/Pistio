package app.pistio.android.data

/**
 * Developer demo switch: `adb shell setprop debug.pistio.demoday 1` makes Start load a made-up morning; `2` stops
 * it 45 s into a lift ride (see DemoDay.midLift), for the live track on a lift.
 */
object DemoSwitch {
    private fun prop(name: String): String = runCatching {
        Class.forName("android.os.SystemProperties").getMethod("get", String::class.java).invoke(null, name) as String
    }.getOrDefault("")

    private fun value(): String = prop("debug.pistio.demoday")

    fun on(): Boolean = value() == "1" || value() == "2"

    fun midLift(): Boolean = value() == "2"

    /** `adb shell setprop debug.pistio.quickthread 1` (debug builds): a short message thread with demo Mihai, for screenshots. */
    val fakeQuickThread: Boolean get() = (app.pistio.android.BuildConfig.DEBUG || app.pistio.android.BuildConfig.TEST_HOOKS) && prop("debug.pistio.quickthread") == "1"

    /** `adb shell setprop debug.pistio.friendsskiing 1`: two made-up friends already skiing, for screenshots. */
    fun friendsSkiing(): Boolean = prop("debug.pistio.friendsskiing") == "1"

    /** Developer replay (tools/replay), debuggable builds (or release with -Ppistio.replay=true) only: `debug.pistio.replay` names a fixture in the app's external files. */
    class Replay(val file: String, val from: Double?, val wallStart: Double?, val speed: Double, val autoStart: Boolean)

    fun replay(context: android.content.Context): Replay? {
        val debuggable = context.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE != 0
        if (!debuggable && !app.pistio.android.BuildConfig.TEST_HOOKS) return null
        val file = prop("debug.pistio.replay").takeIf { it.isNotBlank() } ?: return null
        return Replay(file, prop("debug.pistio.replay.from").toDoubleOrNull(), prop("debug.pistio.replay.wall").toDoubleOrNull(),
            prop("debug.pistio.replay.speed").toDoubleOrNull()?.takeIf { it > 0 } ?: 1.0, prop("debug.pistio.replay.autostart") == "1")
    }

    /** `adb shell setprop debug.pistio.splash 8` holds the splash for 8 s, for screenshots. */
    fun splashSeconds(): Double = runCatching {
        (Class.forName("android.os.SystemProperties").getMethod("get", String::class.java)
            .invoke(null, "debug.pistio.splash") as String).toDouble()
    }.getOrDefault(1.2)
}
