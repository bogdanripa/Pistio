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

    /**
     * Debug builds on the emulator: `adb shell setprop debug.pistio.emugps 1` asks GPS where the app asks for network
     * fixes (the emulator has no Wi-Fi or cell location; `adb emu geo fix` feeds GPS only). Never in release.
     */
    fun emulatorGps(): Boolean = app.pistio.android.BuildConfig.DEBUG && prop("debug.pistio.emugps") == "1"

    /** The priority to use for a "network-grade" fix: balanced, or GPS on the emulator (see [emulatorGps]). */
    fun coarse(): Int = if (emulatorGps()) com.google.android.gms.location.Priority.PRIORITY_HIGH_ACCURACY
        else com.google.android.gms.location.Priority.PRIORITY_BALANCED_POWER_ACCURACY

    /** `adb shell setprop debug.pistio.quickthread 1` (debug builds): a short message thread with demo Mihai, for screenshots. */
    val fakeQuickThread: Boolean get() = (app.pistio.android.BuildConfig.DEBUG || app.pistio.android.BuildConfig.TEST_HOOKS) && prop("debug.pistio.quickthread") == "1"

    /** `adb shell setprop debug.pistio.demomine 1`, with demogroup: the demo chats end with messages of mine, one per checkmark. */
    val demoMine: Boolean get() = prop("debug.pistio.demomine") == "1"

    /** `adb shell setprop debug.pistio.friendsskiing 1`: two made-up friends already skiing, for screenshots. */
    fun friendsSkiing(): Boolean = prop("debug.pistio.friendsskiing") == "1"

    /** `adb shell setprop debug.pistio.demoevents list` (or none, loading, failed), debug builds: made-up events, for screenshots. */
    fun events(): String? = prop("debug.pistio.demoevents").takeIf { app.pistio.android.BuildConfig.DEBUG && it.isNotEmpty() && it != "0" }

    /** `adb shell setprop debug.pistio.closed 1` (debug builds): some slopes and lifts drawn as closed today, for screenshots. */
    val closedWays: Boolean get() = (app.pistio.android.BuildConfig.DEBUG || app.pistio.android.BuildConfig.TEST_HOOKS) && prop("debug.pistio.closed") == "1"

    /** `adb shell setprop debug.pistio.demobadge 1`, debug builds only: an earned badge without the server, for the screen tour. */
    val demoBadge: Boolean get() = app.pistio.android.BuildConfig.DEBUG && prop("debug.pistio.demobadge") == "1"

    /** Developer replay (tools/replay), debuggable builds (or release with -Ppistio.replay=true) only: `debug.pistio.replay` names a fixture in the app's external files. */
    class Replay(val file: String, val from: Double?, val wallStart: Double?, val speed: Double, val autoStart: Boolean)

    fun replay(context: android.content.Context): Replay? {
        val debuggable = context.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE != 0
        if (!debuggable && !app.pistio.android.BuildConfig.TEST_HOOKS) return null
        val file = prop("debug.pistio.replay").takeIf { it.isNotBlank() } ?: return null
        return Replay(file, prop("debug.pistio.replay.from").toDoubleOrNull(), prop("debug.pistio.replay.wall").toDoubleOrNull(),
            prop("debug.pistio.replay.speed").toDoubleOrNull()?.takeIf { it > 0 } ?: 1.0, prop("debug.pistio.replay.autostart") == "1")
    }

    /**
     * `adb shell setprop debug.pistio.reel 1` (debug builds): ad pictures of a made-up day (ReelTest). While it's on, nothing is
     * measured, queued or sent: no lift wait, no upload, and every call to Pistio's server fails before it leaves the phone.
     */
    val reel: Boolean get() = app.pistio.android.BuildConfig.DEBUG && prop("debug.pistio.reel") == "1"
    /** `adb shell setprop debug.pistio.reeltown Ischgl`: where that day is. */
    val reelTown: String get() = prop("debug.pistio.reeltown")

    /** `adb shell setprop debug.pistio.splash 8` holds the splash for 8 s, for screenshots. */
    fun splashSeconds(): Double = runCatching {
        (Class.forName("android.os.SystemProperties").getMethod("get", String::class.java)
            .invoke(null, "debug.pistio.splash") as String).toDouble()
    }.getOrDefault(1.2)
}
