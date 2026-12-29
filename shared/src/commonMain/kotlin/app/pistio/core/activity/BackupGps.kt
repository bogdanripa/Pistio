package app.pistio.core.activity

/**
 * While Battery Saver is on, Android records a ski day from two sources: Google's location service, and the phone's GPS itself in case the
 * first goes quiet with the screen off. This decides when a fix from the GPS counts, so the track isn't drawn twice. Times in seconds.
 */
class BackupGps {
    private var lastMain: Double? = null
    /** Fixes taken from the GPS itself since [takeCount], for the logs. */
    private var used = 0

    /** Location service fixes arrived. */
    fun main(now: Double) { lastMain = now }

    /** A fix from the GPS itself arrived: use it? Only while the location service is quiet. */
    fun use(now: Double): Boolean {
        val quiet = lastMain.let { it == null || now - it > QUIET || now < it }
        if (quiet) used++
        return quiet
    }

    fun takeCount(): Int = used.also { used = 0 }

    companion object { const val QUIET = 5.0 }
}
