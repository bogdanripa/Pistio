package app.pistio.core

import app.pistio.core.telemetry.CrashTrace
import app.pistio.core.telemetry.LogBuffer
import app.pistio.core.telemetry.Telemetry
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CrashTraceTest {
    private fun crash(trace: String) =
        Telemetry.event(1.0, "error", "crash", "previous_run", null, mapOf("trace" to trace)).data["trace"]!!.jsonPrimitive.content

    private val frames = (1..100).joinToString("\n") { "\tat app.pistio.android.ui.Screen$it.show(Screen.kt:$it)" }

    @Test
    fun aCrashKeepsItsWholeTraceAndOtherTextStaysShort() {
        val trace = "java.lang.IllegalStateException: boom\n$frames\nCaused by: java.io.IOException: disk"
        assertTrue(trace.length > 4000)
        assertEquals(trace, crash(trace))
        val other = Telemetry.event(1.0, "error", "sync", "failed", null, mapOf("trace" to trace)).data["trace"]!!.jsonPrimitive.content
        assertEquals(500, other.length)
    }

    @Test
    fun aVeryLongTraceKeepsItsTopAndItsCause() {
        val out = crash("StackOverflowError\n" + (1..20).joinToString("\n") { frames } + "\nCaused by: the real one")
        assertEquals(CrashTrace.MAX, out.length)
        assertTrue(out.startsWith("StackOverflowError") && "… cut …" in out && out.endsWith("Caused by: the real one"))
    }

    @Test
    fun nothingPrivateAnywhereInALongTrace() {
        val out = crash("$frames\nCaused by: x: someone@example.com at 46.234567,-10.826789 Bearer abcdefghijklmnopqrstuvwxyz\nJSON input: ${"z".repeat(5000)}")
        assertFalse("example.com" in out || "46.2345" in out || "10.8267" in out || "abcdefghijklmnop" in out || "z".repeat(500) in out)
        assertTrue("46.235,-10.827" in out)
    }

    @Test
    fun metricKitStacksBecomeOneLinePerFrameCrashedThreadFirst() {
        fun frame(name: String, uuid: String, offset: Int, sub: String = "", samples: Int = 1) =
            """{"binaryUUID":"$uuid","offsetIntoBinaryTextSegment":$offset,"sampleCount":$samples,"binaryName":"$name","address":7170766264${if (sub.isEmpty()) "" else ""","subFrames":[$sub]"""}}"""
        val crashed = frame("libswiftCore.dylib", "S-1", 10, frame("Pistio", "P-1", 20, frame("Pistio", "P-1", 30) + "," + frame("Pistio", "P-1", 40, samples = 5)))
        val json = """{"callStacks":[{"threadAttributed":false,"callStackRootFrames":[${frame("libsystem", "K-1", 1)}]},
            {"threadAttributed":true,"callStackRootFrames":[$crashed]}],"callStackPerThread":true}"""
        val expected = "thread 1 (crashed)\nlibswiftCore.dylib +10 S-1\nPistio +20 P-1\nPistio +40\nthread 0\nlibsystem +1 K-1"
        assertEquals(expected, CrashTrace.metricKit(json))
        assertEquals(expected, CrashTrace.metricKit("""{"callStackTree":$json}"""))
        assertEquals("not json", CrashTrace.metricKit("not json"))
    }

    @Test
    fun anAndroidNotRespondingTraceStartsAtTheMainThread() {
        assertEquals("\"main\" prio=5\n  at a.b", CrashTrace.mainThread("----- pid 1\nheap: lots\n\"main\" prio=5\n  at a.b"))
        assertEquals("nothing", CrashTrace.mainThread("nothing"))
    }

    @Test
    fun aBatchOfCrashesStaysSmallEnoughForTheServer() {
        val b = LogBuffer()
        repeat(30) { b.add(Telemetry.event(it.toDouble(), "error", "crash", "e$it", null, mapOf("trace" to "at a.b.c\n".repeat(3000)))) }
        var sent = 0
        while (true) {
            val batch = b.claim(100)
            if (batch.isEmpty()) break
            assertTrue(Telemetry.logsBody(batch, "d", "ios", "1", "1").encodeToByteArray().size < 256 * 1024)
            sent += batch.size
            b.sent(batch)
        }
        assertEquals(30, sent)
    }
}
