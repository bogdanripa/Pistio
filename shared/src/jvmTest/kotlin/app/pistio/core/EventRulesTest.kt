package app.pistio.core

import app.pistio.core.events.Audience
import app.pistio.core.events.Countries
import app.pistio.core.events.EventPin
import app.pistio.core.events.EventText
import app.pistio.core.events.SkiEvent
import app.pistio.core.events.Whereabouts
import kotlinx.serialization.json.*
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The same cases the server is tested on (server/test/eventrules.test.js): both must agree. And the country outlines. */
class EventRulesTest {
    private val json = Json { ignoreUnknownKeys = true }
    private val cases = json.parseToJsonElement(javaClass.getResource("/event-rules.json")!!.readText()).jsonObject
    private fun JsonObject.text(k: String) = this[k]?.jsonPrimitive?.contentOrNull
    private fun JsonObject.number(k: String) = getValue(k).jsonPrimitive.double

    @Test fun sameCountries() = assertEquals(cases.text("countries"), Countries.CODES.joinToString(" "))

    @Test fun audience() {
        for (c in cases.getValue("audience").jsonArray.map { it.jsonObject }) {
            val rule = c.getValue("rule").takeIf { it !is JsonNull }?.let { json.decodeFromJsonElement(Audience.serializer(), it) }
            val pin = (c["pin"] as? JsonObject)?.let { EventPin(it.number("lat"), it.number("lon")) }
            val at = c["at"] as? JsonObject
            val who = Whereabouts(c.text("home"), c.getValue("current").jsonArray.map { it.jsonPrimitive.content },
                at?.let { Coordinate(it.number("lat"), it.number("lon")) }, at?.number("accuracyM") ?: 0.0)
            assertEquals(c.text("want"), (rule?.matches(who, pin)?.name ?: "NO").lowercase(), c.text("name"))
        }
    }

    @Test fun times() {
        for (c in cases.getValue("times").jsonArray.map { it.jsonObject }) {
            val d = c.getValue("event").jsonObject
            val e = SkiEvent("x", "x", title = EventText("x", "x"), tz = d.text("tz")!!, startDate = d.text("startDate")!!, startTime = d.text("startTime"), endDate = d.text("endDate"), endTime = d.text("endTime"))
            assertEquals(listOf(c.number("startsAt"), c.number("endsAt"), c.number("discoverableUntil")), listOf(e.startsAt, e.endsAt, e.discoverableUntil), c.text("name"))
            assertEquals(c.getValue("multiDay").jsonPrimitive.boolean, e.isMultiDay, c.text("name"))
        }
    }

    @Test fun whichCountry() {
        val root = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "shared/catalog/countries.tsv").isFile }
        val map = Countries.parse(File(root, "shared/catalog/countries.tsv").readText())
        fun at(lat: Double, lon: Double, accuracy: Double = 20.0) = map.around(Coordinate(lat, lon), accuracy)
        assertEquals(listOf("RO"), at(45.35, 25.55), "Sinaia")
        assertEquals(listOf("RO"), at(44.43, 26.10), "Bucharest")
        assertEquals(listOf("RO"), at(44.17, 28.65), "Constanța, on the coast")
        assertEquals(listOf("BG", "RO"), at(43.89, 25.97), "Giurgiu, on the Danube")
        assertEquals(listOf("FR"), at(45.0, 6.12), "Les Deux Alpes")
        assertTrue("IT" in at(46.54, 10.13) && "RO" !in at(46.54, 10.13), "Livigno")
        assertEquals(listOf("AT"), at(47.16, 11.84), "Mayrhofen")
        assertEquals(emptyList(), at(35.0, -40.0), "the Atlantic")
        assertEquals(listOf("BG", "HU", "MD", "PL", "RO", "RS", "SK", "UA"), at(45.9, 25.0, 400_000.0), "a fix that could be anywhere around")
        assertTrue("VA" in at(41.903, 12.453) && "IT" in at(41.903, 12.453))
    }
}
