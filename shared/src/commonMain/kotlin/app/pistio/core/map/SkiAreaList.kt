package app.pistio.core.map

import kotlin.concurrent.Volatile
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * The world's ski areas as this phone knows them, the same for both phones: the list downloaded last, or the one that
 * came with the app until there is one (a first start without a signal still finds every resort).
 *
 * The server publishes `shared/catalog/skiareas.tsv` next to the maps (server/arealist.js), so a resort added, renamed or
 * taken out there reaches every phone without a new build. The phone asks once a day, when the app comes to the front,
 * and only downloads a list that changed. Its last line says how many areas it has: a list cut short, or one that lost
 * half its areas, never replaces the one on the phone.
 *
 * [bundled] reads the app's own copy; [saved] and [version] are the files kept under [LIST] and [VERSION]; [save] writes
 * one of them and says whether it could. Times are epoch seconds. [catalog] can be read from any thread; call the rest
 * from one thread at a time.
 */
class SkiAreaList(bundled: () -> String?, saved: String?, version: String?, private val save: (file: String, text: String) -> Boolean) {
    /** Which list is saved (its ETag), and when it was last found to be the latest. */
    @Serializable
    internal data class Version(val etag: String? = null, val checkedAt: Double = 0.0)

    private val downloaded = saved?.let(::whole)
    private var version = version?.takeIf { downloaded != null }
        ?.let { runCatching { json.decodeFromString(Version.serializer(), it) }.getOrNull() } ?: Version()
    private var lookedAt: Double? = null

    @Volatile
    var catalog: SkiAreaCatalog = downloaded ?: bundled()?.let { SkiAreaCatalog.parse(it) } ?: SkiAreaCatalog.EMPTY
        private set

    /** The version of the saved list, to ask only for a newer one. */
    val etag: String? get() = version.etag

    /** Time to ask for a newer list. A true counts as a look: without an answer, the next one waits [MapFiles.RETRY_AFTER]. */
    fun due(online: Boolean, now: Double): Boolean {
        if (!online || now - version.checkedAt in 0.0..CHECK_AFTER) return false
        lookedAt?.let { if (now - it in 0.0..MapFiles.RETRY_AFTER) return false }
        lookedAt = now
        return true
    }

    /** The saved list is still the latest. */
    fun unchanged(now: Double) = checked(etag, now)

    /** [text] was downloaded. False: it isn't a whole list, and the one on the phone stays. */
    fun received(text: String, etag: String?, now: Double): Boolean {
        val new = whole(text)?.takeIf { it.areas.size >= catalog.areas.size / 2 } ?: return false
        catalog = new
        // Not saved (disk full): it's asked for again after the next start.
        if (save(LIST, text)) checked(etag, now)
        return true
    }

    private fun checked(etag: String?, now: Double) {
        version = Version(etag, now)
        save(VERSION, json.encodeToString(Version.serializer(), version))
    }

    companion object {
        const val ADDRESS = "https://maps.pistioapp.com/v1/skiareas.tsv"
        const val LIST = "skiareas.tsv"
        const val VERSION = "skiareas.json"
        /** A list this old (s) is looked up again. */
        const val CHECK_AFTER = 86_400.0
        private const val END = "#end\t"
        private val json = Json { ignoreUnknownKeys = true }

        /** The list in [text], if all of it is there: its last line counts its areas. */
        private fun whole(text: String): SkiAreaCatalog? {
            val count = text.trimEnd().substringAfterLast('\n').takeIf { it.startsWith(END) }?.removePrefix(END)?.toIntOrNull() ?: return null
            return SkiAreaCatalog.parse(text).takeIf { count > 0 && it.areas.size == count }
        }
    }
}
