package app.pistio.core

import app.pistio.core.map.LiftKind
import app.pistio.core.watch.WatchState
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The lift icons outside the app's own views (Live Activity, Apple Watch, Android notification) are static assets:
 * an SVG per kind in LiftIconAssets/LiftIcons.xcassets and a vector drawable per kind in androidApp. They must
 * draw exactly the shared [app.pistio.core.map.LiftIcons] outlines (docs/brand/make_lift_icons.py writes them), and the kind travels as [LiftKind.key].
 */
class LiftIconAssetsTest {
    private val root = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "LiftIconAssets").isDirectory }

    private fun pathData(file: File, attribute: String): String {
        assertTrue(file.isFile, "missing $file")
        return Regex("""$attribute="([^"]+)"""").find(file.readText())!!.groupValues[1]
    }

    @Test
    fun assetsDrawTheSharedOutlines() {
        for (k in LiftKind.entries) {
            val svg = File(root, "LiftIconAssets/LiftIcons.xcassets/lift_${k.key}.imageset/lift_${k.key}.svg")
            assertEquals(k.iconPath.trim(), pathData(svg, " d"), "iOS asset for $k")
            val contents = File(svg.parentFile, "Contents.json").readText()
            assertTrue("\"template-rendering-intent\" : \"template\"" in contents.replace("\": \"", "\" : \""), "$k is a template image")
            val xml = File(root, "androidApp/src/main/res/drawable/ic_lift_${k.key}.xml")
            assertEquals(k.iconPath.trim(), pathData(xml, "android:pathData"), "Android drawable for $k")
        }
    }

    @Test
    fun kindKeysRoundTripAndUnknownIsGeneric() {
        assertEquals(listOf("gondola", "chair", "cable_car", "drag", "generic"), LiftKind.entries.map { it.key })
        for (k in LiftKind.entries) assertEquals(k, LiftKind.fromKey(k.key))
        assertEquals(LiftKind.GENERIC, LiftKind.fromKey(null))
        assertEquals(LiftKind.GENERIC, LiftKind.fromKey("funitel"))
    }

    @Test
    fun watchStateCarriesTheLiftKind() {
        val s = WatchState(recording = true, activity = "LIFT", lift = LiftKind.GONDOLA.key)
        val json = PistioJson.encodeWatchState(s)
        assertTrue("\"lift\":\"gondola\"" in json, json)
        assertEquals(s, PistioJson.decodeWatchState(json))
        // An older phone sends no "lift": the watch decodes it as null.
        assertEquals(null, PistioJson.decodeWatchState("""{"recording":true,"activity":"LIFT"}""").lift)
    }
}
