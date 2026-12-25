package app.pistio.android

import android.graphics.Color
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.pistio.android.ui.PisteMapOverlay
import app.pistio.core.Coordinate
import app.pistio.core.map.MapWay
import app.pistio.core.map.PisteDifficulty
import app.pistio.core.map.PisteLayers
import app.pistio.core.map.ResortMap
import app.pistio.core.map.WayType
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView

/**
 * The slopes stay on the map when Android empties the GPU layer they're drawn from, which it may do after any frame
 * that doesn't draw it. One made-up red slope and real pixels on the screen: no network, and nothing else is red.
 */
@RunWith(AndroidJUnit4::class)
class MapLinesTest {
    @get:Rule val failShot = FailShot()

    private val middle = Coordinate(45.5930, 25.5540)
    private lateinit var map: MapView

    private fun open(): ActivityScenario<MainActivity> {
        val slope = MapWay(id = "w1", type = WayType.PISTE, difficulty = PisteDifficulty.INTERMEDIATE,
            geometry = (-10..10).map { Coordinate(middle.latitude + it * 0.001, middle.longitude + it * 0.0005) })
        val resort = ResortMap(id = "test", name = "Test", nodes = slope.geometry, edges = emptyList(), ways = mapOf(slope.id to slope), attribution = "")
        val s = T.launch()
        s.onActivity { a ->
            map = MapView(a).apply {
                setUseDataConnection(false)
                overlays += PisteMapOverlay(resort, resources.displayMetrics.density, {}).also { it.layers = PisteLayers.build(resort) }
            }
            a.setContentView(map)
        }
        zoom(14.2)
        s.onActivity { map.controller.setCenter(GeoPoint(middle.latitude, middle.longitude)) }
        settle()
        assertTrue("the slope is on the map to begin with", redPixels() > 1000)
        return s
    }

    private fun zoom(z: Double) = T.inst.runOnMainSync { map.controller.setZoom(z) }

    /** Past the 160 ms after which the lines are drawn from the layer again. */
    private fun settle() = Thread.sleep(1500)

    private fun redPixels(): Int {
        val shot = T.inst.uiAutomation.takeScreenshot().copy(android.graphics.Bitmap.Config.ARGB_8888, false)
        val px = IntArray(shot.width * shot.height)
        shot.getPixels(px, 0, shot.width, 0, 0, shot.width, shot.height)
        return px.count { Color.red(it) > 200 && Color.green(it) < 60 && Color.blue(it) < 70 }
    }

    @Test fun slopesStayAfterATinyZoom() {
        open().use {
            zoom(14.2005)
            settle()
            assertTrue("the slope is still there after a tiny zoom", redPixels() > 1000)
        }
    }

    @Test fun slopesStayAfterZoomingInAndBack() {
        open().use {
            zoom(14.25)
            Thread.sleep(50)
            zoom(14.2)
            settle()
            assertTrue("the slope is still there after zooming in and back", redPixels() > 1000)
        }
    }

    @Test fun slopesStayAfterLeavingTheApp() {
        open().use {
            T.device.pressHome()
            Thread.sleep(3000)
            T.shell("am start -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -n ${T.PKG}/${MainActivity::class.java.name}")
            Thread.sleep(3000)
            assertTrue("the slope is still there back in the app", redPixels() > 1000)
        }
    }
}
