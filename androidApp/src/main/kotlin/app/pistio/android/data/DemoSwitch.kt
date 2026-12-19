package app.pistio.android.data

/** Developer demo switch: `adb shell setprop debug.pistio.demoday 1` makes Start load a made-up morning. */
object DemoSwitch {
    fun on(): Boolean = runCatching {
        Class.forName("android.os.SystemProperties").getMethod("get", String::class.java)
            .invoke(null, "debug.pistio.demoday") as String == "1"
    }.getOrDefault(false)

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
