package app.pistio.core

import app.pistio.core.i18n.Speech
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The language files (shared/strings). That every text exists in both languages is checked by the build itself. */
class TextsTest {
    private val repo = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "shared/strings/en.json").exists() }
    private val en = read("en")
    private val ro = read("ro")

    private fun read(lang: String) = Json.parseToJsonElement(File(repo, "shared/strings/$lang.json").readText()).jsonObject
    private fun forms(e: JsonElement) = if (e is JsonObject) e.mapValues { it.value.jsonPrimitive.content } else mapOf("other" to e.jsonPrimitive.content)
    private fun slots(s: String) = Regex("""\{(\w+)\}""").findAll(s).map { it.groupValues[1] }.toSet()

    @Test fun countsUseTheRightForm() {
        val t = Speech.EN.texts
        assertEquals(listOf("0 runs", "1 run", "5 runs", "101 runs"), listOf(0, 1, 5, 101).map { t.runsCount(it) })
        val r = Speech.RO.texts
        assertEquals(listOf("0 coborâri", "1 coborâre", "5 coborâri", "20 de coborâri", "100 de coborâri", "101 coborâri"),
            listOf(0, 1, 5, 20, 100, 101).map { r.runsCount(it) })
    }

    @Test fun nothingIsEmptyAndRomanianCountsHaveTheirForms() {
        for ((lang, file) in listOf("en" to en, "ro" to ro)) for ((key, v) in file) {
            assertTrue(forms(v).values.none { it.isEmpty() }, "$lang.json: $key is empty")
            if (v is JsonObject) assertTrue(v.keys.containsAll(listOf("one", "other")), "$lang.json: $key")
        }
    }

    /** A name in braces that only one language uses is most likely a typo, unless a form leaves it out on purpose. */
    @Test fun bothLanguagesFillInTheSameNames() {
        for ((key, v) in en) assertEquals(slots(forms(v).getValue("other")), slots(forms(ro.getValue(key)).getValue("other")), key)
    }

    /** The watch app looks its texts up by name, so a wrong name would show nothing. */
    @Test fun theWatchAsksForTextsThatExist() {
        val used = Regex("""\.text\("(\w+)"""").findAll(File(repo, "PistioWatch/WatchHomeView.swift").readText()).map { it.groupValues[1] }.toSet()
        assertTrue(used.size > 15, "$used")
        assertEquals(emptySet(), used - en.keys)
    }

    /** New texts go in the files, not in the code as "English or Romanian". */
    @Test fun noTextIsWrittenInTheCode() {
        val romanian = Regex(""""[^"\n]*[ăâîșțĂÂÎȘȚ][^"\n]*"""")
        // What the skier may say or type, and names of places.
        val allowed = setOf("VoiceCommands.kt")
        val found = listOf("shared/src/commonMain", "androidApp/src/main", "wearApp/src/main", "Pistio", "PistioWatch", "PistioWidgets")
            .flatMap { File(repo, it).walk().filter { f -> f.extension in setOf("kt", "swift") && f.name !in allowed } }
            .flatMap { f -> f.readLines().filter { l -> !l.trim().startsWith("*") && !l.trim().startsWith("/") && romanian.containsMatchIn(l.substringBefore("//")) }.map { "${f.name}: ${it.trim()}" } }
        assertEquals(emptyList(), found)
    }
}
