package app.pistio.core.map

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Links to a resort's page on the web, or to one of its slopes or lifts: https://pistioapp.com/resorts/<resort>/<slope or lift>/
 * (tools/resorts). In the app they open the same place: the resort's page, or that slope's or lift's card on the map.
 *
 * Which ski area and which piece of the map that is stands in a small file next to the page, so new resorts and slopes need no new build.
 */
object ResortLinks {
    data class Link(val resort: String, val way: String?)

    /** [way]: the map's id of the slope or lift ("osm-way-123"), null when the link is about the whole resort. */
    data class Place(val area: String, val way: String?)

    @Serializable
    private data class Page(val id: String, val features: List<Feature> = emptyList())

    @Serializable
    private data class Feature(val s: String, val ids: List<String> = emptyList())

    private val json = Json { ignoreUnknownKeys = true }
    private val pattern = Regex("""^https://(?:www\.)?pistioapp\.com/resorts/([a-z0-9-]{1,80})(?:/([a-z0-9-]{1,120}))?/?(?:[?#].*)?$""")

    /** What a link is about; null for any other link, the page of all resorts too. */
    fun parse(link: String): Link? = pattern.find(link.trim())?.let { m -> Link(m.groupValues[1], m.groupValues[2].ifEmpty { null }) }

    /** Where it says which ski area [link] is about. */
    fun address(link: Link): String = "https://pistioapp.com/resorts/${link.resort}/list.json"

    /** The place [link] is about, from the text at [address]. A slope that left the map: its resort. Null when the text isn't a resort's. */
    fun place(link: Link, text: String): Place? {
        val page = runCatching { json.decodeFromString(Page.serializer(), text) }.getOrNull() ?: return null
        return Place(page.id, link.way?.let { w -> page.features.firstOrNull { it.s == w }?.ids?.firstOrNull() })
    }

    /** The ski area with this id: one of the app's own, or the catalog's. */
    fun area(id: String, catalog: SkiAreaCatalog): ResortInfo? = ResortInfo.preset(id)
        ?: ResortInfo.presetsInCatalog.entries.firstOrNull { it.value == id }?.let { ResortInfo.preset(it.key) }
        ?: catalog.areas.firstOrNull { it.id == id }
}
