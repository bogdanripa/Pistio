package app.pistio.android

import android.app.Activity
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.SystemClock
import android.view.Choreographer
import android.view.FrameMetrics
import android.view.MotionEvent
import app.pistio.core.telemetry.LagMeter

/**
 * How fast the app answers (see [app.pistio.core.telemetry.LagMeter]; `Lag.swift` on the iPhone). The main thread only takes
 * the time, when the finger goes up, when the control acts, and at the few frames after it; the rest is done on the log thread.
 */
object Lag {
    /** When the last finger went up, and when we heard of it: later, if the app was busy. */
    private var up = 0L
    private var heard = 0L
    private var pending = false
    private var visit = 0
    @Volatile private var control: String? = null
    @Volatile private var usedAt = 0L

    /** Every touch on the app's own window, before anything acts on it. A dialog or a sheet has its own window: its taps count from where they act. */
    fun touch(e: MotionEvent) {
        if (e.actionMasked == MotionEvent.ACTION_UP) { up = e.eventTime; heard = SystemClock.uptimeMillis() }
    }

    /** [name] acts now: the frames of the next tenth of a second say when its result is on screen. */
    fun tapped(name: String) {
        if (Looper.myLooper() != Looper.getMainLooper()) return // said, not tapped
        val now = SystemClock.uptimeMillis()
        control = name; usedAt = now
        if (pending) return
        pending = true
        // Something that acts long after the finger isn't its doing, and each finger counts once.
        val finger = up.takeIf { it > 0 && now - heard < 1000 }
        up = 0
        val during = visit
        val answer = LagMeter.Answer(now.toDouble())
        val frames = Choreographer.getInstance()
        frames.postFrameCallback(object : Choreographer.FrameCallback {
            override fun doFrame(frameTimeNanos: Long) {
                if (during != visit) return
                if (!answer.frame(SystemClock.uptimeMillis().toDouble())) { frames.postFrameCallback(this); return }
                pending = false
                Usage.answered(name, (answer.shown - (finger ?: now)).toInt(), finger?.let { (now - it).toInt() })
            }
        })
    }

    /** The app left the screen: what was being timed isn't about the app any more. */
    fun left() { visit++; pending = false; up = 0 }

    private val frames by lazy { Handler(HandlerThread("pistio-frames").apply { start() }.looper) }

    /** Android times every frame of [activity] itself and tells us on a thread of our own; one that took too long is a freeze. */
    fun watch(activity: Activity) {
        runCatching {
            // Frames wait behind a slow one, and that wait is in their own time too: only what comes after the frame before counts.
            var over = 0L
            activity.window.addOnFrameMetricsAvailableListener({ _, m, _ ->
                val start = m.getMetric(FrameMetrics.INTENDED_VSYNC_TIMESTAMP) / 1_000_000
                val end = start + m.getMetric(FrameMetrics.TOTAL_DURATION) / 1_000_000
                val from = maxOf(start, over)
                over = maxOf(over, end)
                val ms = (end - from).toInt()
                // A window's first frame is the app starting.
                if (ms >= LagMeter.FREEZE && m.getMetric(FrameMetrics.FIRST_DRAW_FRAME) != 1L && Diag.foreground) {
                    Usage.froze(ms, control, if (control == null) null else (from - usedAt).toInt().coerceAtLeast(0))
                }
            }, frames)
        }
    }
}
