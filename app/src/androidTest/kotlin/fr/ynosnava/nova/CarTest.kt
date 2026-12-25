package fr.ynosnava.nova

import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.media.ImageReader
import androidx.car.app.model.Action
import androidx.car.app.model.Row
import androidx.car.app.model.SearchTemplate
import androidx.car.app.model.Template
import androidx.car.app.navigation.model.NavigationTemplate
import androidx.car.app.navigation.model.RoutePreviewNavigationTemplate
import androidx.car.app.navigation.model.RoutingInfo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import fr.ynosnava.nova.TestHost.Companion.DONE
import fr.ynosnava.nova.core.*
import fr.ynosnava.nova.nav.LocationSource
import fr.ynosnava.nova.nav.NavSession
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Un trajet complet depuis la voiture, sur un écran de 800 × 480 : recherche, choix, guidage, arrêt. */
@RunWith(AndroidJUnit4::class)
class CarTest {
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val out = File(inst.targetContext.getExternalFilesDir(null), "tour").apply { mkdirs() }

    private fun <T : Any> wait(what: String, find: () -> T?): T { repeat(160) { find()?.let { return it }; Thread.sleep(400) }; error("Attente vaine : $what") }
    private fun tap(a: Action) = a.onClickDelegate!!.sendClick(DONE)
    private fun push(f: Fix) = inst.runOnMainSync { LocationSource.push(f) }

    @Test fun voiture() {
        for (p in listOf(android.Manifest.permission.ACCESS_FINE_LOCATION, android.Manifest.permission.ACCESS_COARSE_LOCATION)) inst.uiAutomation.grantRuntimePermission(inst.targetContext.packageName, p)
        val reader = ImageReader.newInstance(800, 480, PixelFormat.RGBA_8888, 3)
        fun shot(name: String) {
            val i = reader.acquireLatestImage() ?: error("Rien n'est dessiné sur l'écran de la voiture")
            val p = i.planes[0]
            val b = Bitmap.createBitmap(p.rowStride / p.pixelStride, i.height, Bitmap.Config.ARGB_8888).apply { copyPixelsFromBuffer(p.buffer) }
            File(out, "$name.png").outputStream().use { Bitmap.createBitmap(b, 0, 0, 800, 480).compress(Bitmap.CompressFormat.PNG, 100, it) }
            i.close()
        }
        LocationSource.simulated = true
        push(Fix(LatLon(48.8020, 2.3290), 0.0, null, 5.0, System.currentTimeMillis()))
        val host = TestHost(inst.targetContext, reader.surface, 800, 480, 160)
        host.connect()
        Thread.sleep(15_000); push(Fix(LatLon(48.8020, 2.3290), 0.0, null, 5.0, System.currentTimeMillis())); Thread.sleep(3000); shot("20-voiture-libre")

        val first = host.template() as NavigationTemplate
        assertNull(first.navigationInfo)
        tap(first.actionStrip!!.actions.first { it.title.toString() == "Rechercher" })
        val search = wait("recherche") { host.template() as? SearchTemplate }
        search.searchCallbackDelegate.sendSearchSubmitted("Dijon", DONE)
        val found = wait("lieux") { (host.template() as? SearchTemplate)?.itemList?.items?.filterIsInstance<Row>()?.firstOrNull { it.title.toString() == "Dijon" } }
        found.onClickDelegate!!.sendClick(DONE)
        val preview = wait("itinéraires") { (host.template() as? RoutePreviewNavigationTemplate)?.takeIf { it.itemList != null } }
        Thread.sleep(6000); shot("21-voiture-choix")
        tap(preview.navigateAction!!)
        wait("guidage") { host.trip }
        assertTrue(host.navigating)
        wait("zones") { NavSession.state.value?.hazards?.takeIf { it.isNotEmpty() } }

        val r = NavSession.state.value!!.route
        fun drive(from: Double, to: Double, v: Double) { var d = from; while (d < to) { push(Fix(r.path.pointAt(d), v, r.path.bearingAt(d), 4.0, System.currentTimeMillis())); d += v; Thread.sleep(1000) } }
        val split = r.steps.first { s -> s.sign?.isMotorway == true && s.along > 5000 && r.lanes.any { it.along > s.along - 900 && it.along <= s.along + 3 } }
        val lane = r.lanes.last { it.along <= split.along + 3 }.along
        drive(lane - 480, lane - 330, 25.0); Thread.sleep(6000); shot("22-voiture-voies")
        val t = host.template() as NavigationTemplate
        val step = (t.navigationInfo as RoutingInfo).currentStep!!
        assertTrue(step.lanes.isNotEmpty() && step.lanesImage != null && step.maneuver != null)
        assertTrue(step.cue.toString(), step.cue.toString().contains("A 6"))
        assertTrue(t.destinationTravelEstimate!!.remainingTimeSeconds > 3600)
        val h = NavSession.state.value!!.hazards.first { it.start > 4000 }
        drive(h.start - 500, h.start - 400, 33.0); Thread.sleep(6000); shot("23-voiture-zone")
        for (l in listOf(Look.FAIRPHONE, Look.PAPIER)) for (t in listOf(fr.ynosnava.nova.data.Theme.NIGHT, fr.ynosnava.nova.data.Theme.DAY)) {
            fr.ynosnava.nova.data.Settings.update { it.copy(look = l, theme = t) }; Thread.sleep(6000); shot("44-voiture-$l-$t")
        }
        fr.ynosnava.nova.data.Settings.update { it.copy(charge = true) }; Thread.sleep(12000); shot("55-voiture-bornes"); fr.ynosnava.nova.data.Settings.update { it.copy(charge = false) }
        // Une image à la place de la flèche : elle passe aussi sur l'écran de la voiture.
        val ctx = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
        val art = android.graphics.Bitmap.createBitmap(600, 900, android.graphics.Bitmap.Config.ARGB_8888).also { b -> android.graphics.Canvas(b).apply {
            val q = android.graphics.Paint(1); q.color = 0xFFE5484D.toInt(); drawRoundRect(120f, 40f, 480f, 860f, 130f, 130f, q); q.color = 0xFF1C2020.toInt(); drawRoundRect(170f, 220f, 430f, 380f, 50f, 50f, q); drawRoundRect(170f, 640f, 430f, 740f, 40f, 40f, q) } }
        val f = java.io.File(ctx.cacheDir, "auto.png").also { it.outputStream().use { o -> art.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, o) } }
        val v = fr.ynosnava.nova.map.Cursor.import(ctx, android.net.Uri.fromFile(f))
        fr.ynosnava.nova.data.Settings.update { it.copy(arrowImage = v) }; Thread.sleep(3000); shot("47-voiture-image")
        fr.ynosnava.nova.data.Settings.update { it.copy(arrowImage = 0) }
        fr.ynosnava.nova.data.Settings.update { it.copy(look = Look.NOVA, theme = fr.ynosnava.nova.data.Theme.NIGHT) }; Thread.sleep(3000)

        // La flèche avance sans à-coup : image après image, jamais un bond.
        val car = fr.ynosnava.nova.map.NovaMapDebug.car!!
        val seen = ArrayList<Pair<Long, LatLon>>()
        inst.runOnMainSync { car.onFrame = { seen += System.nanoTime() / 1_000_000 to it } }
        drive(h.start - 380, h.start - 180, 25.0)
        inst.runOnMainSync { car.onFrame = null }
        val hops = seen.zipWithNext { a, b -> (b.first - a.first) to distance(a.second, b.second) }.drop(5)
        // À 25 m/s, l'ancien défaut donnait un bond de 25 m à chaque point GPS. L'émulateur, lui, peut rater des images.
        val far = hops.count { it.second > 10 }; val inTiny = hops.filter { it.second < 5 }.sumOf { it.second } / hops.sumOf { it.second }
        val report = "${hops.size} images, $far bonds, ${(inTiny * 100).toInt()} % du chemin en pas de moins de 5 m, plus grand ${hops.maxOf { it.second }} m ; " + hops.filter { it.second > 5 }.joinToString { "${it.second.toInt()} m en ${it.first} ms" }
        android.util.Log.w("Nova", "fluidité : $report")
        assertTrue(report, hops.size > 40 && far <= 2 && inTiny > .6)

        // Les autres itinéraires, sans quitter le trajet.
        val before = NavSession.state.value!!.route
        tap((host.template() as NavigationTemplate).actionStrip!!.actions.first { it.title.toString() == "Itinéraires" })
        val others = wait("autres itinéraires") { (host.template() as? RoutePreviewNavigationTemplate)?.takeIf { it.itemList != null } }
        Thread.sleep(4000); shot("26-voiture-itineraires")
        tap(others.navigateAction!!)
        wait("nouvel itinéraire") { NavSession.state.value?.route?.takeIf { it !== before } }
        assertTrue(host.navigating); inst.runOnMainSync { NavSession.take(before) }
        wait("zones") { NavSession.state.value?.hazards?.takeIf { it.isNotEmpty() } }; push(Fix(r.path.pointAt(h.start - 400), 6.0, r.path.bearingAt(h.start - 400), 4.0, 0)); Thread.sleep(3000)

        // Les boutons + et − : le niveau tient quand la vitesse change, et la flèche reste suivie.
        val map = fr.ynosnava.nova.map.NovaMapDebug.car!!
        fun level(): Double { var z = 0.0; inst.runOnMainSync { z = map.map!!.cameraPosition.zoom }; return z }
        fun buttons() = (host.template() as NavigationTemplate).mapActionStrip!!.actions
        fun last() = host.template().let { LocationSource.fix.value!!.at }
        repeat(3) { tap(buttons()[1]); Thread.sleep(400) }; Thread.sleep(1500)
        val low = fr.ynosnava.nova.data.Settings.now.carZoom!!; assertTrue("${level()} au lieu de $low", kotlin.math.abs(level() - low) < .05); shot("24-voiture-moins")
        drive(h.start - 400, h.start - 370, 6.0); Thread.sleep(1500); assertTrue("à 20 km/h : ${level()}", kotlin.math.abs(level() - low) < .05 && map.following)
        repeat(4) { tap(buttons()[0]); Thread.sleep(400) }; Thread.sleep(1500)
        assertTrue("${level()}, parti de $low", kotlin.math.abs(level() - low - 2.4) < .05 && map.following); shot("25-voiture-plus")
        inst.runOnMainSync { val p = map.map!!.projection.toScreenLocation(org.maplibre.android.geometry.LatLng(last().lat, last().lon)); assertTrue("flèche à ${p.x}, ${p.y}", p.x in 350f..650f && p.y in 200f..480f) }
        inst.runOnMainSync { fr.ynosnava.nova.data.Settings.update { it.copy(carZoom = null) } }

        // Glisser la carte fait apparaître « Recentrer ».
        host.scroll(120f, 0f); Thread.sleep(1500)
        tap((host.template() as NavigationTemplate).actionStrip!!.actions.first { it.title.toString() == "Recentrer" })

        // Chaque manœuvre du trajet doit donner un modèle accepté.
        for (s in r.steps.drop(1)) { push(Fix(r.path.pointAt((s.along - 60).coerceAtLeast(0.0)), 15.0, null, 4.0, 0)); val x: Template = host.template(); assertTrue(x is NavigationTemplate) }
        tap((host.template() as NavigationTemplate).actionStrip!!.actions.first { it.title.toString() in listOf("Arrêter", "Terminer") })
        Thread.sleep(1000)
        assertFalse(host.navigating); assertNull(NavSession.state.value)
        host.close()
    }
}
