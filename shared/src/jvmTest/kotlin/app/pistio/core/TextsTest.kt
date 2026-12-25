package app.pistio.core

import app.pistio.core.i18n.Lang
import app.pistio.core.i18n.SettingsWords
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

/** The language files (shared/strings). That every text exists in every language is checked by the build itself. */
class TextsTest {
    private val repo = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "shared/strings/en.json").exists() }
    private val en = read("en")

    private fun read(lang: String) = Json.parseToJsonElement(File(repo, "shared/strings/$lang.json").readText()).jsonObject
    private fun forms(e: JsonElement) = if (e is JsonObject) e.mapValues { it.value.jsonPrimitive.content } else mapOf("other" to e.jsonPrimitive.content)

    @Test fun countsUseTheRightForm() {
        val t = Speech.EN.texts
        assertEquals(listOf("0 runs", "1 run", "5 runs", "101 runs"), listOf(0, 1, 5, 101).map { t.runsCount(it) })
        val r = Speech.RO.texts
        val p = Speech.of(Lang.PL).texts
        assertEquals(listOf("0 zjazdów", "1 zjazd", "3 zjazdy", "5 zjazdów", "12 zjazdów", "22 zjazdy"), listOf(0, 1, 3, 5, 12, 22).map { p.runsCount(it) })
        val f = Speech.of(Lang.FR).texts
        assertEquals(listOf("0 descente", "1 descente", "2 descentes"), listOf(0, 1, 2).map { f.runsCount(it) })
        assertEquals(listOf("1 discesa", "2 discese"), listOf(1, 2).map { Speech.of(Lang.IT).texts.runsCount(it) })
        assertEquals(listOf("1 Abfahrt", "2 Abfahrten"), listOf(1, 2).map { Speech.of(Lang.DE).texts.runsCount(it) })
        assertEquals(listOf("0 coborâri", "1 coborâre", "5 coborâri", "20 de coborâri", "100 de coborâri", "101 coborâri"),
            listOf(0, 1, 5, 20, 100, 101).map { r.runsCount(it) })
    }

    @Test fun nothingIsEmptyAndCountsHaveTheirForms() {
        for ((lang, file) in Lang.entries.map { it.tag to read(it.tag) }) for ((key, v) in file) {
            assertTrue(forms(v).values.none { it.isEmpty() }, "$lang.json: $key is empty")
            val wanted = if (lang == "pl") setOf("one", "few", "other") else setOf("one", "other")
            if (v is JsonObject) assertTrue(v.keys.containsAll(wanted), "$lang.json: $key")
        }
    }

    /** The watch app looks its texts up by name, so a wrong name would show nothing. */
    @Test fun theWatchAsksForTextsThatExist() {
        val used = Regex("""\.text\("(\w+)"""").findAll(File(repo, "PistioWatch/WatchHomeView.swift").readText()).map { it.groupValues[1] }.toSet()
        assertTrue(used.size > 15, "$used")
        assertEquals(emptySet(), used - en.keys)
    }

    /** The phone's language picks ours; one we don't have reads English. */
    @Test fun thePhonesLanguagePicksOurs() {
        val tags = listOf("de-AT", "fr_CH", "it", "pl-PL", "ro-RO", "en-GB", "es-ES", "fro", "", null)
        assertEquals(listOf(Lang.DE, Lang.FR, Lang.IT, Lang.PL, Lang.RO, Lang.EN, Lang.EN, Lang.EN, Lang.EN, Lang.EN), tags.map { Lang.fromTag(it) })
        assertEquals("Language", SettingsWords.language(Speech.EN))
        assertEquals("Language · Sprache", SettingsWords.language(Speech.of(Lang.DE)))
    }

    /** New texts go in the files, not in the code as "English or Romanian". */
    @Test fun noTextIsWrittenInTheCode() {
        val romanian = Regex(""""[^"\n]*[ăâîșțĂÂÎȘȚ][^"\n]*"""")
        // What the skier may say or type (matched, never shown), names of resorts, made-up events, and the language's own name.
        val vocabulary = setOf("VoiceCommands.kt", "SpokenRequests.kt", "LiftQuestions.kt", "VoiceInput.swift", "WayEnds.kt", "ResortMap.kt", "ResortInfo.kt", "ResortHours.kt", "Explore.kt", "DemoEvents.kt")
        val names = setOf("\"Română\"")
        val found = listOf("shared/src/commonMain", "androidApp/src/main", "wearApp/src/main", "Pistio", "PistioWatch", "PistioWidgets")
            .flatMap { File(repo, it).walk().filter { f -> f.extension in setOf("kt", "swift") && f.name !in vocabulary } }
            .flatMap { f -> f.readLines().filter { l ->
                !l.trim().startsWith("*") && !l.trim().startsWith("/") && romanian.findAll(l.substringBefore("//")).any { it.value !in names }
            }.map { "${f.name}: ${it.trim()}" } }
        assertEquals(emptyList(), found)
    }
}
