package app.pistio.android.data

/** Developer demo switch: `adb shell setprop debug.pistio.demoday 1` makes Start load a made-up morning. */
object DemoSwitch {
    fun on(): Boolean = runCatching {
        Class.forName("android.os.SystemProperties").getMethod("get", String::class.java)
            .invoke(null, "debug.pistio.demoday") as String == "1"
    }.getOrDefault(false)
}
