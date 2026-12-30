package app.pistio.core.map

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * The saved map of one area: which version it is (the file's ETag, null when it came another way), when it was last
 * checked, and which [MapFiles.EDITION] the app knew then.
 */
@Serializable
data class MapVersion(val etag: String? = null, val checkedAt: Double, val edition: Int = 0)

/** What the phone remembers about its saved ski-area maps, next to them on disk. */
@Serializable
data class MapVersions(val areas: Map<String, MapVersion> = emptyMap()) {
    fun etag(id: String): String? = areas[id]?.etag

    /** [id]'s saved map was downloaded, or found to be the latest, at [now]. */
    fun checked(id: String, etag: String?, now: Double) = copy(areas = areas + (id to MapVersion(etag, now, MapFiles.EDITION)))

    /**
     * Time to ask for a newer map of [id]: a week after the last check, or after [savedAt] (the file's date) for a map
     * saved before versions were kept. A date in the future (the phone's clock was wrong) counts as long ago. A map from
     * before the last [MapFiles.EDITION] is due at once.
     */
    fun due(id: String, savedAt: Double, now: Double): Boolean =
        isOldEdition(id) || now - (areas[id]?.checkedAt ?: savedAt) !in 0.0..MapFiles.CHECK_AFTER

    private fun isOldEdition(id: String) = (areas[id]?.edition ?: 0) < MapFiles.EDITION
}

/**
 * Ready-made ski-area maps (server/maps.js): one file per area of the bundled catalog, and per preset, served by
 * Cloudflare. The content is what POST /api/area answers. Areas found any other way have no file.
 */
object MapFiles {
    private const val BASE = "https://maps.pistioapp.com/v1/"

    /**
     * Raise it when the maps start to hold something the app shows, so saved maps are looked up again the next time they
     * open instead of up to a week later. 1: towns. 2: heights. 3: ski rentals.
     */
    const val EDITION = 3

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
