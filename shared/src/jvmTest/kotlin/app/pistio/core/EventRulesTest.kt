package app.pistio.core

import app.pistio.core.events.Audience
import app.pistio.core.events.Countries
import app.pistio.core.events.EventPin
import app.pistio.core.events.EventText
import app.pistio.core.events.SkiEvent
import app.pistio.core.events.Whereabouts
import app.pistio.core.events.of
import app.pistio.core.map.SkiAreaCatalog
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

    private val root = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "shared/catalog/countries.tsv").isFile }

    @Test fun whichCountry() {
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

    @Test fun whichResort() {
        val catalog = SkiAreaCatalog.parse(File(root, "shared/catalog/skiareas.tsv").readText())
        fun at(town: String?, country: String, pin: EventPin? = null) = catalog.of(SkiEvent("x", "x", title = EventText("x"), tz = "UTC", startDate = "2027-01-01", locality = town, country = country, pin = pin))?.name
        assertEquals(listOf("Les Deux Alpes", "Val Thorens", "Livigno", "Serre-Chevalier"), listOf(at("Les Deux Alpes", "FR"), at("Val Thorens", "FR"), at("Livigno", "IT"), at("Serre Chevalier", "FR")))
        assertEquals("Sinaia", at("Anywhere", "RO", EventPin(45.36, 25.52)))
        assertEquals("Livigno", at("Livigno", "IT", EventPin(46.5386, 10.1357)), "a bigger neighbour's box covers it too")
        val same = catalog.areas.groupBy { it.name to catalog.country(it.id) }.values.first { it.size > 1 && it[0].name.isNotEmpty() && it[0].box.center.distanceTo(it[1].box.center) > 20_000 }.take(2)
        for (r in same) {
            val c = r.box.center
            assertEquals(r.id, catalog.of(SkiEvent("x", "x", title = EventText("x"), tz = "UTC", startDate = "2027-01-01", locality = r.name, country = catalog.country(r.id)!!, pin = EventPin(c.latitude, c.longitude)))?.id, "two called ${r.name}")
        }
        assertEquals(null, at("Bucharest", "RO")); assertEquals(null, at("Livigno", "FR")); assertEquals(null, at(null, "FR"))
    }
}
