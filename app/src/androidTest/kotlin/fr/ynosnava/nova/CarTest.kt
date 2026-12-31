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
        // Deux doigts sur la carte : le point entre eux ne bouge pas, et plus rien ne part tout seul.
        val look = fr.ynosnava.nova.map.NovaMapDebug.car!!
        fun under(x: Float, y: Float): LatLon { lateinit var p: LatLon; inst.runOnMainSync { p = look.map!!.projection.fromScreenLocation(android.graphics.PointF(x, y)).let { LatLon(it.latitude, it.longitude) } }; return p }
        fun zoomed(): Double { var z = 0.0; inst.runOnMainSync { z = look.map!!.cameraPosition.zoom }; return z }
        val spot = under(560f, 180f); val wide = zoomed()
        host.pinch(560f, 180f, 1.05f, 40); Thread.sleep(800)
        assertTrue("zoom ${zoomed()} depuis $wide", kotlin.math.abs(zoomed() - wide - 2.815) < .05)
        assertTrue("le point a bougé de ${distance(spot, under(560f, 180f))} m", distance(spot, under(560f, 180f)) < 150)
        host.pinch(560f, 180f, 1 / 1.05f, 40); Thread.sleep(800); assertTrue(distance(spot, under(560f, 180f)) < 600 && kotlin.math.abs(zoomed() - wide) < .05); shot("27-voiture-regarde")
        val calm = wait("choix sans compte à rebours") { host.template() as? androidx.car.app.navigation.model.MapWithContentTemplate }
        assertTrue((calm.contentTemplate as androidx.car.app.model.ListTemplate).singleList!!.items.size == preview.itemList!!.items.size)
        tap(calm.actionStrip!!.actions.first { it.title.toString() == "Démarrer" })
        wait("guidage") { host.trip }
        assertTrue(host.navigating)
        wait("zones") { NavSession.state.value?.hazards?.takeIf { it.isNotEmpty() } }

        val r = NavSession.state.value!!.route
        fun drive(from: Double, to: Double, v: Double) { var d = from; while (d < to) { push(Fix(r.path.pointAt(d), v, r.path.bearingAt(d), 4.0, System.currentTimeMillis())); d += v; Thread.sleep(1000) } }
        val split = r.steps.first { s -> s.sign?.isMotorway == true && s.along > 5000 && r.lanes.any { it.along > s.along - 900 && it.along <= s.along + 3 } }
        val lane = r.lanes.last { it.along <= split.along + 3 }.along
        drive(lane - 480, lane - 330, 25.0); Thread.sleep(6000); shot("22-voiture-voies")
        val t = host.template() as NavigationTemplate
        val info = t.navigationInfo as RoutingInfo; val step = info.currentStep!!
        // Les voies partent dans l'image du carrefour : l'hôte la garde toujours, même quand la place manque.
        assertTrue(info.junctionImage != null && step.lanes.isEmpty() && step.maneuver != null && step.cue.toString().length <= 24)
        assertTrue(host.trip!!.steps.first().lanes.isNotEmpty())
        val app = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
        fun card(name: String, w: Int, h: Int, block: android.graphics.Canvas.() -> Unit) = File(out, "$name.png").outputStream().use { Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { b -> android.graphics.Canvas(b).apply { drawColor(0xFF3E63A8.toInt()); block() } }.compress(Bitmap.CompressFormat.PNG, 100, it) }
        card("22b-voies-image", 800, 480) {
            drawBitmap((step.maneuver!!.icon!!.icon!!.loadDrawable(app) as android.graphics.drawable.BitmapDrawable).bitmap, 40f, 20f, null)
            drawBitmap((info.junctionImage!!.icon!!.loadDrawable(app) as android.graphics.drawable.BitmapDrawable).bitmap, 40f, 260f, null)
        }
        card("22d-voies-variees", 800, 480) {
            val a = fr.ynosnava.nova.core.LaneArrow.STRAIGHT; val r = fr.ynosnava.nova.core.LaneArrow.SLIGHT_RIGHT
            fun lane(good: Boolean, use: fr.ynosnava.nova.core.LaneArrow?, vararg l: fr.ynosnava.nova.core.LaneArrow) = fr.ynosnava.nova.core.Lane(l.toList(), good, use)
            drawBitmap(fr.ynosnava.nova.map.Icons.lanesCard(listOf(lane(false, null, a), lane(false, null, a), lane(true, r, r), lane(true, r, r)), -1), 40f, 40f, null)
            drawBitmap(fr.ynosnava.nova.map.Icons.lanesCard(listOf(lane(false, null, a), lane(true, r, a, r), lane(true, r, r), lane(false, null, a), lane(false, null, a), lane(false, null, a), lane(false, null, a)), -1), 40f, 260f, null)
        }
        card("22c-ronds-points", 1200, 480) {
            listOf(fr.ynosnava.nova.core.Ring(emptyList(), 95.0) to 1, fr.ynosnava.nova.core.Ring.of(186.0, listOf(213.0), 159.0, 2) to 2, fr.ynosnava.nova.core.Ring.of(359.0, listOf(89.0, 1.0), 275.0, 3) to 3,
                fr.ynosnava.nova.core.Ring.of(0.0, listOf(90.0, 0.0, 270.0), 178.0, 4) to 4, fr.ynosnava.nova.core.Ring.of(0.0, listOf(100.0, 60.0, 0.0, 300.0), 262.0, 5) to 5).forEachIndexed { i, (r, n) ->
                drawBitmap(fr.ynosnava.nova.map.Icons.turn(fr.ynosnava.nova.core.Turn.ROUNDABOUT, n, 192, 0xFFFFFFFF.toInt(), r), 20f + i * 235, 20f, null)
                drawBitmap(fr.ynosnava.nova.map.Icons.turn(fr.ynosnava.nova.core.Turn.ROUNDABOUT, n, 80, 0xFFFFFFFF.toInt(), r), 60f + i * 235, 300f, null)
            }
        }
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
        // L'image reste dans le sens de la route, quel que soit le cap, et s'incline à peine dans les virages.
        val angles = ArrayList<Double>(); val shape = r.path
        for (d in listOf(1500.0, 3000.0, 6000.0)) { drive(d, d + 60, 12.0); inst.runOnMainSync { look.onFrame = { angles += look.drawnAngle } }; drive(d + 72, d + 180, 12.0); inst.runOnMainSync { look.onFrame = null }; Thread.sleep(1500); inst.runOnMainSync { angles += look.drawnAngle }; shot("48-image-${d.toInt()}"); assertTrue("au repos : ${angles.last()}", kotlin.math.abs(angles.last()) < 1.5) }
        assertTrue("angles ${angles.map { it.toInt() }}", angles.all { kotlin.math.abs(it) < 25 } && angles.size > 30)
        // Un lecteur de musique couvre la droite : la position se replace dans ce qui reste.
        host.areas(android.graphics.Rect(330, 0, 730, 410), android.graphics.Rect(0, 0, 730, 410)); Thread.sleep(1500); shot("28-voiture-seule")
        fun spotX(): Float { var x = 0f; inst.runOnMainSync { x = look.map!!.projection.toScreenLocation(LocationSource.fix.value!!.at.let { org.maplibre.android.geometry.LatLng(it.lat, it.lon) }).x }; return x }
        assertTrue("seule : ${spotX()}", spotX() in 500f..560f)
        host.areas(android.graphics.Rect(0, 0, 800, 410), android.graphics.Rect(0, 0, 440, 410)); Thread.sleep(1500); shot("29-voiture-musique")
        assertTrue("avec la musique : ${spotX()}", spotX() in 350f..415f)
        host.areas(android.graphics.Rect(0, 0, 800, 410), android.graphics.Rect(0, 0, 800, 410)); Thread.sleep(800)
        drive(h.start + 40, h.start + 100, 20.0); Thread.sleep(1500); shot("23b-voiture-dans-la-zone")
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
        inst.runOnMainSync { val p = map.map!!.projection.toScreenLocation(org.maplibre.android.geometry.LatLng(last().lat, last().lon)); assertTrue("flèche à ${p.x}, ${p.y}", p.x in 330f..650f && p.y in 200f..480f) }
        inst.runOnMainSync { fr.ynosnava.nova.data.Settings.update { it.copy(carZoom = null) } }

        // Deux doigts pendant le trajet : la carte vous suit toujours.
        val before2 = level(); host.pinch(300f, 100f, .96f, 20); Thread.sleep(900); assertTrue("suivie : ${map.following}, ${level()} depuis $before2", map.following && level() < before2 - .8)
        inst.runOnMainSync { fr.ynosnava.nova.data.Settings.update { it.copy(carZoom = null) } }
        // Glisser la carte fait apparaître « Recentrer » ; les boutons + et − n'y ramènent pas.
        repeat(8) { host.scroll(30f, 0f); Thread.sleep(16) }; Thread.sleep(1500)
        assertFalse(map.following); val far0 = level(); tap(buttons()[0]); Thread.sleep(900); assertTrue("${level()} depuis $far0", !map.following && kotlin.math.abs(level() - far0 - .6) < .05)
        tap((host.template() as NavigationTemplate).actionStrip!!.actions.first { it.title.toString() == "Recentrer" })

        // Chaque manœuvre du trajet doit donner un modèle accepté.
        for (s in r.steps.drop(1)) { push(Fix(r.path.pointAt((s.along - 60).coerceAtLeast(0.0)), 15.0, null, 4.0, 0)); val x: Template = host.template(); assertTrue(x is NavigationTemplate) }
        tap((host.template() as NavigationTemplate).actionStrip!!.actions.first { it.title.toString() in listOf("Arrêter", "Terminer") })
        Thread.sleep(1000)
        assertFalse(host.navigating); assertNull(NavSession.state.value)
        host.close()
    }
}
