package app.pistio.android.data

import java.util.concurrent.ConcurrentHashMap

/**
 * Which of the app's own location requests and foreground services are running now: "screen" (the map, only while
 * Pistio is on screen), "recording" (the recording service: a day, route guidance or regrouping), "burst" (up to
 * 5 minutes after a lift-base geofence). Logged as `location bg_state` each time the app goes to the background,
 * so a location arrow with no day recording shows up in the logs.
 */
object LocationUse {
    private val updates = ConcurrentHashMap.newKeySet<String>()
    private val services = ConcurrentHashMap.newKeySet<String>()

    fun updating(name: String, on: Boolean) { if (on) updates += name else updates -= name }
    fun foreground(name: String, on: Boolean) { if (on) services += name else services -= name }

    val updating: Boolean get() = updates.isNotEmpty()
    val fgs: Boolean get() = services.isNotEmpty()
    fun names(): List<String> = (updates + services).toSortedSet().toList()

    /** Debug builds only: the last `bg_state`, for the instrumented tests. */
    @Volatile var lastBgState: Map<String, Any?>? = null
}
