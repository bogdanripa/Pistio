package app.pistio.core.telemetry

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlin.math.round

/** Crash traces, made to fit one log event whole and to hold nothing private. */
object CrashTrace {
    /** The longest trace sent (characters). The server stores up to 24,000 for a crash event. */
    const val MAX = 16_000
    /** A stack frame is shorter than this; a longer line is a message quoting data, so its end goes. */
    private const val MAX_LINE = 400
    private val decimals = Regex("-?\\d{1,3}\\.\\d{4,}")

    /**
     * [s] line by line without emails, tokens or exact positions. When it is still too long, the middle goes: the
     * top says what crashed, and the end holds the original "Caused by".
     */
    fun clean(s: String, max: Int = MAX): String {
        val text = s.lineSequence().joinToString("\n") { line ->
            Telemetry.redact(line).replace(decimals) { m -> "${round(m.value.toDouble() * 1000) / 1000}" }
                .let { if (it.length > MAX_LINE) it.take(MAX_LINE) + "…" else it }
        }
        if (text.length <= max) return text
        val cut = "\n… cut …\n"
        val tail = max / 3
        return text.take(max - tail - cut.length) + cut + text.takeLast(tail)
    }

    /** An Android "not responding" trace from the main thread on: what comes before is the state of the system. */
    fun mainThread(s: String): String = s.indexOf("\"main\" ").let { if (it > 0) s.substring(it) else s }

    /**
     * An iOS MetricKit call stack (its JSON is mostly field names) as one line per frame,
     * `Pistio +123456 <binary UUID>`, which tools/crashes/symbolicate.py turns into functions and lines. The thread
     * that crashed comes first and whole, then the start of the others while there's room. In a hang report a frame
     * can lead to several others: the one seen most often is followed.
     */
    fun metricKit(json: String, max: Int = MAX): String = runCatching {
        val root = Json.parseToJsonElement(json).jsonObject
        val tree = root["callStackTree"] as? JsonObject ?: root
        val stacks = tree["callStacks"]!!.jsonArray.map { it.jsonObject }
        val attributed = stacks.indexOfFirst { it["threadAttributed"]?.jsonPrimitive?.booleanOrNull == true }.coerceAtLeast(0)
        val seen = mutableSetOf<String>()
        val out = StringBuilder()
        for (i in listOf(attributed) + stacks.indices.filter { it != attributed }) {
            val frames = frames(stacks[i], if (i == attributed) 200 else 15, seen)
            val text = (if (i == attributed) "thread $i (crashed)" else "thread $i") + "\n" + frames.joinToString("") { "$it\n" }
            if (out.isNotEmpty() && out.length + text.length > max) break
            out.append(text)
        }
        out.toString().trimEnd()
    }.getOrElse { json }

    private fun frames(stack: JsonObject, limit: Int, seen: MutableSet<String>): List<String> {
        val out = mutableListOf<String>()
        var next: List<JsonElement> = stack["callStackRootFrames"]?.jsonArray ?: emptyList()
        while (next.isNotEmpty() && out.size < limit) {
            val f = next.map { it.jsonObject }.maxBy { it["sampleCount"]?.jsonPrimitive?.intOrNull ?: 0 }
            val name = f["binaryName"]?.jsonPrimitive?.contentOrNull ?: "?"
            val uuid = f["binaryUUID"]?.jsonPrimitive?.contentOrNull
            val offset = f["offsetIntoBinaryTextSegment"]?.jsonPrimitive?.longOrNull
            // Each binary's UUID once is enough to find its symbols.
            out += "$name +$offset" + if (uuid != null && seen.add(uuid)) " $uuid" else ""
            next = f["subFrames"]?.jsonArray ?: emptyList()
        }
        return out
    }
}
