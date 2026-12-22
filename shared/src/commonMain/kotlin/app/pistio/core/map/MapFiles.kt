package app.pistio.core.map

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** The saved map of one area: which version it is (the file's ETag, null when it came another way) and when it was last checked. */
@Serializable
data class MapVersion(val etag: String? = null, val checkedAt: Double)

/** What the phone remembers about its saved ski-area maps, next to them on disk. */
@Serializable
data class MapVersions(val areas: Map<String, MapVersion> = emptyMap()) {
    fun etag(id: String): String? = areas[id]?.etag

    /** [id]'s saved map was downloaded, or found to be the latest, at [now]. */
    fun checked(id: String, etag: String?, now: Double) = copy(areas = areas + (id to MapVersion(etag, now)))

    /**
     * Time to ask for a newer map of [id]: a week after the last check, or after [savedAt] (the file's date) for a map
     * saved before versions were kept. A date in the future (the phone's clock was wrong) counts as long ago.
     */
    fun due(id: String, savedAt: Double, now: Double): Boolean = now - (areas[id]?.checkedAt ?: savedAt) !in 0.0..MapFiles.CHECK_AFTER
}

/**
 * Ready-made ski-area maps (server/maps.js): one file per area of the bundled catalog, and per preset, served by
 * Cloudflare. The content is what POST /api/area answers. Areas found any other way have no file.
 */
object MapFiles {
    private const val BASE = "https://maps.pistioapp.com/v1/"

    /** A saved map opens as it is; after this long (s) the phone looks for a newer one in the background. */
    const val CHECK_AFTER = 7 * 86_400.0
    /** After a look that got no answer, the next one waits this long (s). */
    const val RETRY_AFTER = 3_600.0

    fun url(id: String): String? = if (id.startsWith("ska-") || ResortInfo.preset(id) != null) "$BASE$id.json" else null

    private val json = Json { ignoreUnknownKeys = true }
    fun encode(v: MapVersions): String = json.encodeToString(MapVersions.serializer(), v)
    /** Unreadable: nothing is known, so every map counts from its file's date. */
    fun decode(s: String?): MapVersions = s?.let { runCatching { json.decodeFromString(MapVersions.serializer(), it) }.getOrNull() } ?: MapVersions()
}
