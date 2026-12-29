package app.pistio.android

import android.os.Process
import android.os.SystemClock
import app.pistio.core.telemetry.LoadMeter
import java.io.File

/** The app's memory and processor use for the logs (see [LoadMeter]; `Memory.swift` on the iPhone). Reading them takes well under a millisecond. */
object Load {
    private val meter = LoadMeter(iphone = false)

    fun sample(onScreen: Boolean = Diag.foreground): Map<String, Any> = runCatching {
        val status = File("/proc/self/status").readLines()
        fun mb(key: String) = status.firstOrNull { it.startsWith("$key:") }?.filter(Char::isDigit)?.toIntOrNull()?.let { it / 1024 } ?: 0
        val rt = Runtime.getRuntime()
        synchronized(meter) { meter.sample(mb("VmRSS") + mb("VmSwap"), Process.getElapsedCpuTime() / 1000.0, SystemClock.elapsedRealtime() / 1000.0, onScreen) } +
            mapOf("memory_peak_mb" to mb("VmHWM"), "heap_mb" to ((rt.totalMemory() - rt.freeMemory()) shr 20).toInt(), "heap_max_mb" to (rt.maxMemory() shr 20).toInt())
    }.getOrDefault(emptyMap())
}
