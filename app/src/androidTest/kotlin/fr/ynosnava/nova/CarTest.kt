package fr.ynosnava.nova

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.graphics.Rect
import android.media.ImageReader
import androidx.car.app.ScreenManager
import androidx.car.app.SurfaceContainer
import androidx.car.app.model.Template
import androidx.car.app.navigation.model.NavigationTemplate
import androidx.car.app.navigation.model.RoutePreviewNavigationTemplate
import androidx.car.app.navigation.model.RoutingInfo
import androidx.car.app.testing.SessionController
import androidx.car.app.testing.TestCarContext
import androidx.lifecycle.Lifecycle
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import fr.ynosnava.nova.car.NovaCarSession
import fr.ynosnava.nova.car.PreviewScreen
import fr.ynosnava.nova.core.*
import fr.ynosnava.nova.nav.LocationSource
import fr.ynosnava.nova.nav.NavSession
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** L'écran de la voiture, avec un faux hôte : ce que la surface reçoit, et les modèles envoyés. 800 × 480, comme un Media Display 8 pouces. */
@RunWith(AndroidJUnit4::class)
class CarTest {
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val out = File(inst.targetContext.getExternalFilesDir(null), "tour").apply { mkdirs() }
    private fun <T> ui(block: () -> T): T { var v: T? = null; inst.runOnMainSync { v = block() }; @Suppress("UNCHECKED_CAST") return v as T }
    private fun until(what: String, ok: () -> Boolean) { repeat(240) { if (ui(ok)) return; Thread.sleep(250) }; assertTrue("Attente vaine : $what", false) }

    @Test fun voiture() {
        val reader = ImageReader.newInstance(800, 480, PixelFormat.RGBA_8888, 3)
        fun shot(name: String) {
            val i = reader.acquireLatestImage() ?: return
            val p = i.planes[0]
            val b = Bitmap.createBitmap(p.rowStride / p.pixelStride, i.height, Bitmap.Config.ARGB_8888).apply { copyPixelsFromBuffer(p.buffer) }
            File(out, "$name.png").outputStream().use { Bitmap.createBitmap(b, 0, 0, 800, 480).compress(Bitmap.CompressFormat.PNG, 100, it) }
            i.close()
        }
        LocationSource.simulated = true
        val start = LatLon(48.8020, 2.3290)
        ui { LocationSource.push(Fix(start, 0.0, null, 5.0, System.currentTimeMillis())) }
        val car = ui { TestCarContext.createCarContext(inst.targetContext) }
        val session = NovaCarSession()
        ui { SessionController(session, car, Intent()).moveToState(Lifecycle.State.RESUMED) }
        ui { session.renderer.surface.onSurfaceAvailable(SurfaceContainer(reader.surface, 800, 480, 160)); session.renderer.surface.onVisibleAreaChanged(Rect(0, 0, 800, 410)) }
        Thread.sleep(12_000); shot("20-voiture-libre")
        val screens = ui { car.getCarService(ScreenManager::class.java) }
        fun template(): Template = ui { screens.top.onGetTemplate() }
        assertTrue(template() is NavigationTemplate)

        ui { screens.push(PreviewScreen(car, session.renderer, Place("Dijon", "21000", LatLon(47.3220, 5.0415)))) }
        until("itinéraires") { (screens.top.onGetTemplate() as? RoutePreviewNavigationTemplate)?.itemList != null }
        Thread.sleep(5000); shot("21-voiture-choix")
        ui { (template0(screens) as RoutePreviewNavigationTemplate).navigateAction!!.onClickDelegate!!.sendClick(object : androidx.car.app.OnDoneCallback {}) }
        until("guidage") { NavSession.state.value?.guidance != null }
        until("zones") { NavSession.state.value!!.hazards.isNotEmpty() }
        val r = NavSession.state.value!!.route
        fun drive(from: Double, to: Double, v: Double) { var d = from; while (d < to) { ui { LocationSource.push(Fix(r.path.pointAt(d), v, r.path.bearingAt(d), 4.0, System.currentTimeMillis())) }; d += v; Thread.sleep(1000) } }
        val split = r.steps.first { s -> s.sign?.isMotorway == true && s.along > 5000 && r.lanes.any { it.along > s.along - 900 && it.along <= s.along + 3 } }
        val lane = r.lanes.last { it.along <= split.along + 3 }.along
        drive(lane - 480, lane - 330, 25.0); Thread.sleep(5000); shot("22-voiture-voies")
        val info = (template() as NavigationTemplate).navigationInfo as RoutingInfo
        assertTrue(info.currentStep!!.lanes.isNotEmpty() && info.currentStep!!.lanesImage != null)
        assertTrue(info.currentStep!!.cue.toString().contains("A 6"))
        assertTrue((template() as NavigationTemplate).destinationTravelEstimate != null)
        val h = NavSession.state.value!!.hazards.first { it.start > 4000 }
        drive(h.start - 500, h.start - 400, 33.0); Thread.sleep(5000); shot("23-voiture-zone")
        // Chaque étape du trajet doit donner un modèle que l'hôte accepte.
        for (s in r.steps.drop(1)) { ui { LocationSource.push(Fix(r.path.pointAt((s.along - 60).coerceAtLeast(0.0)), 15.0, null, 4.0, 0)) }; template() }
        ui { NavSession.stop() }
        assertEquals(null, (template() as NavigationTemplate).navigationInfo)
    }

    private fun template0(s: ScreenManager): Template = s.top.onGetTemplate()
}
