package app.pistio.android.data

/**
 * Developer demo switch: `adb shell setprop debug.pistio.demoday 1` makes Start load a made-up morning; `2` stops
 * it 45 s into a lift ride (see DemoDay.midLift), for the live track on a lift.
 */
object DemoSwitch {
    private fun value(): String = runCatching {
        Class.forName("android.os.SystemProperties").getMethod("get", String::class.java)
            .invoke(null, "debug.pistio.demoday") as String
    }.getOrDefault("")

    fun on(): Boolean = value() == "1" || value() == "2"

    fun midLift(): Boolean = value() == "2"

    /** `adb shell setprop debug.pistio.friendsskiing 1`: two made-up friends already skiing, for screenshots. */
    fun friendsSkiing(): Boolean = runCatching {
        Class.forName("android.os.SystemProperties").getMethod("get", String::class.java)
            .invoke(null, "debug.pistio.friendsskiing") as String == "1"
    }.getOrDefault(false)

    /** `adb shell setprop debug.pistio.splash 8` holds the splash for 8 s, for screenshots. */
    fun splashSeconds(): Double = runCatching {
        (Class.forName("android.os.SystemProperties").getMethod("get", String::class.java)
            .invoke(null, "debug.pistio.splash") as String).toDouble()
    }.getOrDefault(1.2)
}
