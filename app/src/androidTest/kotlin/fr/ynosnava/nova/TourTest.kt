package fr.ynosnava.nova

import android.Manifest
import android.graphics.Bitmap
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import fr.ynosnava.nova.core.*
import fr.ynosnava.nova.data.Repository
import fr.ynosnava.nova.data.Settings
import fr.ynosnava.nova.data.Theme
import fr.ynosnava.nova.map.NovaMapDebug
import fr.ynosnava.nova.nav.LocationSource
import fr.ynosnava.nova.nav.NavSession
import fr.ynosnava.nova.ui.Screen
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.time.Instant

/** Le tour de l'appli sur un vrai Android, avec les vrais services, et une capture à chaque étape. */
@RunWith(AndroidJUnit4::class)
class TourTest {
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val out = File(inst.targetContext.getExternalFilesDir(null), "tour").apply { mkdirs() }
    private val paris = LatLon(48.8020, 2.3290)

    private fun shot(name: String) { inst.uiAutomation.takeScreenshot()?.let { b -> File(out, "$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) } } }
    private fun ui(block: () -> Unit) = inst.runOnMainSync(block)
    private fun until(what: String, seconds: Int = 60, ok: () -> Boolean) {
        repeat(seconds * 4) { var v = false; ui { v = ok() }; if (v) return; Thread.sleep(250) }
        shot("echec"); assertTrue("Attente vaine : $what", false)
    }
    private fun drive(r: Route, from: Double, to: Double, speed: Double) {
        var d = from
        while (d < to) { ui { LocationSource.push(Fix(r.path.pointAt(d), speed, r.path.bearingAt(d), 4.0, System.currentTimeMillis())) }; d += speed; Thread.sleep(1000) }
    }

    @Test fun tour() {
        for (p in listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.POST_NOTIFICATIONS)) inst.uiAutomation.grantRuntimePermission(inst.targetContext.packageName, p)
        LocationSource.simulated = true
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var act: MainActivity
            scenario.onActivity { act = it }
            val vm = act.vm
            ui { LocationSource.push(Fix(paris, 0.0, null, 5.0, System.currentTimeMillis())) }
            Thread.sleep(20_000); until("stations") { vm.stations.size > 5000 }; Thread.sleep(3000); shot("01-accueil")
            inst.uiAutomation.executeShellCommand("cmd uimode night yes").close()
            for ((z, n) in listOf(13.0 to "a", 11.0 to "b", 9.0 to "c")) { ui { NovaMapDebug.last?.center(paris, z) }; Thread.sleep(7000); shot("01$n-carburant") }

            ui { vm.station = vm.stations.first { Fuel.GPL in it.prices && Fuel.E10 in it.prices } }; Thread.sleep(1500); shot("01d-station"); ui { vm.station = null }
            // Un seuil modifié change la couleur, sans toucher aux autres carburants.
            ui { Settings.update { it.copy(ranges = mapOf(Fuel.GPL to PriceRange(1.3, 1.5))) } }; Thread.sleep(3000); shot("01e-seuils")
            assertTrue(Settings.now.range(Fuel.GPL).level(1.2) == PriceLevel.LOW && Settings.now.range(Fuel.E10) == Fuel.E10.range)
            ui { Settings.init(act) }; assertTrue("seuil gardé", Settings.now.range(Fuel.GPL) == PriceRange(1.3, 1.5))
            ui { Settings.update { it.copy(ranges = emptyMap()) } }
            // La boussole : carte de travers, puis nord, puis notre orientation, puis nord.
            val map = NovaMapDebug.last!!
            fun bearing() = map.map!!.cameraPosition.bearing
            ui { map.follow(true) }; Thread.sleep(1500)
            ui { map.follow(false); map.map!!.moveCamera(org.maplibre.android.camera.CameraUpdateFactory.newLatLngZoom(org.maplibre.android.geometry.LatLng(48.70, 2.10), 12.0)); map.map!!.moveCamera(org.maplibre.android.camera.CameraUpdateFactory.bearingTo(60.0)) }; Thread.sleep(800); shot("01k-boussole-travers")
            ui { map.toggleOrientation() }; Thread.sleep(1500); ui { assertTrue("nord : ${bearing()}", kotlin.math.abs(Compass.turn(0.0, bearing())) < 1 && !map.headingUp && !map.following)
                val c = map.map!!.cameraPosition.target!!; assertTrue("la carte n'a pas bougé : $c", distance(LatLon(c.latitude, c.longitude), LatLon(48.70, 2.10)) < 20) }
            ui { map.toggleOrientation() }; Thread.sleep(700); ui { assertTrue("au loin, toujours le nord", !map.headingUp && !map.following); map.follow(true) }; Thread.sleep(1200)
            ui { map.toggleOrientation(); map.setHeading(120.0) }
            repeat(12) { Thread.sleep(700); ui { map.setHeading(120.0) } }
            ui { assertTrue("orientée : ${bearing()}", map.headingUp && map.following && kotlin.math.abs(Compass.turn(120.0, bearing())) < 1) }
            Thread.sleep(1500); shot("01l-boussole-orientee"); ui { android.util.Log.i("Nova", "boussole : ${bearing()}") }
            ui { map.toggleOrientation() }; Thread.sleep(1500); ui { assertTrue("retour au nord : ${bearing()}", kotlin.math.abs(Compass.turn(0.0, bearing())) < 1) }
            // Les calques : lignes ferrées, sans carburants, puis la photo aérienne.
            ui { Settings.update { it.copy(showFuel = false, showRails = true) }; NovaMapDebug.last?.center(LatLon(48.8566, 2.3522), 12.0) }
            until("lignes") { vm.tracks.size > 500 }; assertTrue("RER, métro et tram", vm.tracks.map { it.label }.toSet().containsAll(listOf("A", "14", "T3a", "J")))
            Thread.sleep(8000); shot("01f-lignes"); ui { NovaMapDebug.last?.center(LatLon(48.8566, 2.3522), 9.6) }; Thread.sleep(6000); shot("01g-lignes-loin")
            ui { vm.layers = true; Settings.update { it.copy(satellite = true) }; NovaMapDebug.last?.center(LatLon(48.8583, 2.2945), 15.5) }; Thread.sleep(12_000); shot("01h-calques")
            ui { vm.layers = false; Settings.update { it.copy(showRails = false, showFuel = true) }; NovaMapDebug.last?.center(paris, 13.5) }; Thread.sleep(10_000); shot("01i-satellite")
            ui { NovaMapDebug.last?.center(paris, 18.5) }; Thread.sleep(8000); shot("01j-satellite-pres")
            ui { Settings.update { it.copy(satellite = false) } }; Thread.sleep(3000)
            ui { vm.searchFor(fr.ynosnava.nova.ui.Target.TO); vm.type("gare de lyon paris") }
            until("recherche") { !vm.results.value.isNullOrEmpty() }; Thread.sleep(1500); shot("02-recherche")

            // Burger King : sur la carte, puis ailleurs.
            ui { vm.type("burger king") }; until("burger king") { !vm.results.value.isNullOrEmpty() && !vm.results.busy }
            ui { vm.showOnMap() }; until("résultats sur la carte") { (vm.found.value?.size ?: 0) > 2 }
            ui { vm.pointed = 1 }; Thread.sleep(6000); shot("02b-carte")
            inst.uiAutomation.executeShellCommand("input swipe 900 700 200 700 400").close(); Thread.sleep(2500)
            assertTrue("le bouton de zone", vm.mapMoved); shot("02c-zone")
            ui { vm.searchHere(LatLon(45.70, 4.75) to LatLon(45.80, 4.95)) }; until("Lyon") { !vm.found.busy }
            assertTrue(vm.found.value!!.isNotEmpty() && vm.found.value!!.all { it.at.lat in 45.69..45.81 })

            // Voiture, vers Dijon : autoroute, péages, voies.
            ui { vm.choose(Place("Dijon", "21000", LatLon(47.3220, 5.0415))) }
            until("itinéraire voiture") { !vm.routes.value.isNullOrEmpty() }
            until("durées", 90) { vm.durations.containsKey(TravelMode.TRANSIT) }
            Thread.sleep(6000); shot("03-voiture")
            // Des étapes : chacune se glisse au mieux, puis l'ordre se change.
            ui { vm.pickMode(TravelMode.CAR); vm.addStop(Place("Auxerre", "", LatLon(47.7982, 3.5738))); vm.addStop(Place("Fontainebleau", "", LatLon(48.4047, 2.7016))) }
            until("étapes") { vm.routes.value?.firstOrNull()?.stops?.size == 2 }; Thread.sleep(6000); shot("03b-etapes")
            assertTrue("${vm.stops}", vm.stops.map { it.name } == listOf("Fontainebleau", "Auxerre"))
            val short = vm.routes.value!!.first().length
            // Le doigt tient la poignée d'Auxerre et la remonte d'un rang.
            val d = act.resources.displayMetrics.density
            val grip = inst.uiAutomation.rootInActiveWindow.let { root -> fun find(n: android.view.accessibility.AccessibilityNodeInfo?): android.graphics.Rect? { if (n == null) return null; if (n.contentDescription?.toString() == "Déplacer Auxerre") return android.graphics.Rect().also(n::getBoundsInScreen); for (i in 0 until n.childCount) find(n.getChild(i))?.let { return it }; return null }; find(root) }!!
            inst.uiAutomation.executeShellCommand("input swipe ${grip.centerX()} ${grip.centerY()} ${grip.centerX()} ${grip.centerY() - (50 * d).toInt()} 4000").close(); Thread.sleep(3500); shot("03c-glisse")
            until("ordre changé") { vm.stops.map { it.name } == listOf("Auxerre", "Fontainebleau") && !vm.routes.value.isNullOrEmpty() }
            assertTrue("le détour rallonge", vm.routes.value!!.first().length > short); Thread.sleep(4000); shot("03d-ordre")
            ui { vm.start() }; until("départ") { NavSession.state.value?.stops?.size == 2 }
            val e = NavSession.state.value!!.route
            drive(e, 0.0, 60.0, 8.0); Thread.sleep(3000); shot("03e-guidage-etapes")
            ui { vm.stages = true }; Thread.sleep(1200); shot("03f-panneau")
            ui { NavSession.revise(listOf(Place("Fontainebleau", "", LatLon(48.4047, 2.7016)), NavSession.state.value!!.destination)) }
            until("étape retirée", 40) { NavSession.state.value?.let { it.stops.size == 1 && !it.rerouting && it.route !== e } == true }
            val f = NavSession.state.value!!.route; val mark = f.stops.single()
            drive(f, mark - 300, mark - 200, 14.0); Thread.sleep(2500); ui { vm.stages = false }; Thread.sleep(1000); shot("03g-approche-etape")
            drive(f, mark - 100, mark + 60, 10.0); assertTrue("étape atteinte", NavSession.state.value!!.stops.isEmpty() && !NavSession.state.value!!.guidance!!.arrived)
            ui { NavSession.stop(); LocationSource.push(Fix(paris, 0.0, null, 5.0, System.currentTimeMillis())); vm.clearStops(); vm.refresh() }; until("itinéraire direct") { !vm.routes.value.isNullOrEmpty() }
            ui { vm.start() }
            until("zones radar", 60) { NavSession.state.value?.hazards?.isNotEmpty() == true }
            val r = NavSession.state.value!!.route
            drive(r, 0.0, 60.0, 8.0); Thread.sleep(3000); shot("04-guidage-ville")
            // Les autres itinéraires, sans quitter le guidage.
            ui { vm.compare() }; until("autres itinéraires", 40) { vm.others?.value != null }
            assertTrue("aucun autre", vm.others!!.value!!.isNotEmpty()); Thread.sleep(3000); shot("04b-itineraires")
            ui { vm.other = 1 }; Thread.sleep(2500); shot("04c-autre-choisi")
            ui { vm.takeOther() }; Thread.sleep(3000); assertTrue("itinéraire pris", NavSession.state.value!!.route !== r && vm.others == null); shot("04d-pris")
            ui { NavSession.take(r) }; until("zones de retour", 30) { NavSession.state.value?.hazards?.isNotEmpty() == true }
            // Approche d'une bifurcation d'autoroute avec voies.
            val split = r.steps.first { s -> s.sign?.isMotorway == true && r.lanes.any { it.along > s.along - 700 && it.along <= s.along + 30 } }
            val lane = r.lanes.last { it.along <= split.along + 30 }.along
            drive(r, lane - 420, lane - 300, 25.0); Thread.sleep(6000); shot("05-voies")
            val t = r.tolls.first(); drive(r, t - 1300, t - 1200, 33.0); Thread.sleep(6000); shot("06-peage")
            val h = NavSession.state.value!!.hazards.first { it.start > 3000 }; drive(r, h.start - 500, h.start - 400, 33.0); Thread.sleep(6000); shot("07-zone")
            for (l in Look.entries.dropLast(1)) for (t in listOf(Theme.NIGHT, Theme.DAY)) { ui { Settings.update { it.copy(look = l, theme = t) } }; Thread.sleep(6000); shot("40-trajet-$l-$t") }
            ui { Settings.update { it.copy(look = Look.NOVA, theme = Theme.NIGHT) } }
            assertTrue("rien avant la zone", NavSession.state.value!!.guidance!!.hazard == null)
            drive(r, h.start + 20, h.start + 120, 25.0); Thread.sleep(1500); shot("07b-dans-la-zone")
            NavSession.state.value!!.guidance!!.let { g -> assertTrue("${g.hazard}", kotlin.math.abs(g.hazard!! - (h.end - g.along)) < 1) }
            // Un écart : l'itinéraire doit se recalculer seul.
            val side = offset(r.path.pointAt(h.start), 400.0, r.path.bearingAt(h.start) + 90)
            repeat(6) { i -> ui { LocationSource.push(Fix(offset(side, i * 20.0, 90.0), 20.0, 90.0, 4.0, System.currentTimeMillis())) }; Thread.sleep(400) }
            until("recalcul", 40) { NavSession.state.value?.route !== r && NavSession.state.value?.rerouting == false }
            ui { NavSession.stop(); vm.home() }

            // Transports, puis remplacement d'une étape.
            ui { LocationSource.push(Fix(paris, 0.0, null, 5.0, System.currentTimeMillis())); vm.pickMode(TravelMode.TRANSIT); vm.go(Place("Tour Eiffel", "Paris", LatLon(48.8583, 2.2945))) }
            until("transports") { !vm.journeys.value.isNullOrEmpty() }; Thread.sleep(7000); shot("08-transports")
            for (j in vm.journeys.value!!) { val wait = java.time.Duration.between(Instant.now(), j.start).toMinutes(); assertTrue("départ dans $wait min", wait in -3..180) }
            ui { vm.openJourney(vm.journeys.value!!.first()) }; Thread.sleep(4000); shot("09-detail")
            val last = vm.journey!!.legs.lastIndex
            ui { vm.replace(last, LegKind.BIKE) }
            until("remplacement") { !vm.editing }
            assertTrue("${vm.editError}", vm.journey!!.legs.last().kind == LegKind.BIKE); Thread.sleep(3000); shot("10-velo")
            ui { vm.guide(vm.journey!!.legs.last()) }
            until("guidage vélo") { NavSession.state.value != null }
            val b = NavSession.state.value!!.route; drive(b, 0.0, 30.0, 5.0); Thread.sleep(3000); shot("11-guidage-velo")
            ui { NavSession.stop(); vm.home() }

            ui { vm.around(paris) }
            until("arrêts") { !vm.nearby.value.isNullOrEmpty() }
            ui { vm.openStop(vm.nearby.value!!.maxBy { it.kinds.size }) }
            until("horaires") { !vm.departures.value.isNullOrEmpty() }; Thread.sleep(1000); shot("12-horaires")
            ui { vm.openTrip(vm.departures.value!!.first()) }
            until("arrêts de la ligne") { vm.trip.value != null }; Thread.sleep(1000); shot("13-ligne")
            ui { vm.home(); vm.open(Screen.TRAFFIC) }; Thread.sleep(1500); shot("14-trafic")
            // Les bornes électriques, de près puis de loin.
            ui { vm.home(); Settings.update { it.copy(charge = true) }; NovaMapDebug.last?.center(paris, 13.0) }
            until("bornes", 60) { vm.chargers.size > 20_000 }; Thread.sleep(5000); shot("50-bornes")
            ui { NovaMapDebug.last?.center(paris, 9.5) }; Thread.sleep(5000); shot("51-bornes-loin")
            ui { vm.station = vm.chargers.first { it.city == "Electra" && it.charger!!.best.high != null } }; Thread.sleep(1200); shot("52-borne"); ui { vm.station = null; vm.settings(fr.ynosnava.nova.ui.Tab.CAR) }; Thread.sleep(1200); shot("53-bornes-reglages")
            ui { vm.home(); Settings.update { it.copy(theme = Theme.DAY, look = Look.PAPIER) }; NovaMapDebug.last?.center(paris, 13.0) }; Thread.sleep(6000); shot("54-bornes-papier")
            ui { Settings.update { it.copy(charge = false, theme = Theme.NIGHT, look = Look.NOVA) } }
            // Une image importée, deux fois plus haute que large, à moitié transparente, avec des marges vides.
            val art = android.graphics.Bitmap.createBitmap(1200, 1600, android.graphics.Bitmap.Config.ARGB_8888).also { b -> android.graphics.Canvas(b).apply {
                val p = android.graphics.Paint().apply { color = 0xFFE5484D.toInt() }; drawRoundRect(400f, 300f, 900f, 1300f, 200f, 200f, p); p.color = 0x80FFFFFF.toInt(); drawRect(480f, 500f, 820f, 720f, p) } }
            val png = java.io.File(act.cacheDir, "essai.png").also { f -> f.outputStream().use { art.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) } }
            val version = fr.ynosnava.nova.map.Cursor.import(act, android.net.Uri.fromFile(png))
            val got = fr.ynosnava.nova.map.Cursor(image = version).arrow(act, 100)
            assertTrue("proportions ${got.width}×${got.height}", got.height == 100 && got.width == 50 && android.graphics.Color.alpha(got.getPixel(0, 0)) < 40 && android.graphics.Color.alpha(got.getPixel(25, 60)) == 255)
            ui { vm.settings(fr.ynosnava.nova.ui.Tab.LOOK) }; Thread.sleep(1500); shot("45-apparence")
            ui { Settings.update { it.copy(arrowImage = version, arrowColor = 0xFFF062A8.toInt()) } }; Thread.sleep(1500); shot("46-apparence-image")
            for (l in listOf(Look.FAIRPHONE, Look.PAPIER)) for (t in listOf(Theme.NIGHT, Theme.DAY)) {
                ui { vm.home(); Settings.update { it.copy(look = l, theme = t) }; NovaMapDebug.last?.center(paris, 11.5) }; Thread.sleep(6000); shot("41-accueil-$l-$t")
                ui { vm.settings(fr.ynosnava.nova.ui.Tab.LOOK) }; Thread.sleep(1500); shot("42-reglages-$l-$t")
            }
            // Le thème personnel : trois couleurs, puis tout l'écran suit.
            for ((n, c) in listOf("violet" to CustomColors(0xFFEFE6FF.toInt(), 0xFF1B1030.toInt(), 0xFFFF7AB8.toInt()), "moyen" to CustomColors(0xFFBFD8C2.toInt(), 0xFF6B7280.toInt(), 0xFFFFD43B.toInt()))) for (t in listOf(Theme.NIGHT, Theme.DAY)) {
                ui { vm.home(); Settings.update { it.copy(look = Look.CUSTOM, theme = t, custom = c) } }; Thread.sleep(5000); shot("48-perso-$n-$t")
                ui { vm.settings(fr.ynosnava.nova.ui.Tab.LOOK) }; Thread.sleep(1200); shot("49-perso-reglages-$n-$t")
            }
            ui { Settings.init(act) }; assertTrue("couleurs gardées", Settings.now.custom.accent == 0xFFFFD43B.toInt() && Settings.now.look == Look.CUSTOM)
            ui { Settings.update { it.copy(look = Look.PAPIER, theme = Theme.DAY) } }
            val dry = vm.stations.first { Fuel.GPL in it.out && Fuel.E10 in it.prices }
            ui { vm.home(); vm.station = dry }; Thread.sleep(1500); shot("43-rupture"); ui { vm.station = null }
            ui { Settings.init(act) }; assertTrue("thème gardé", Settings.now.arrowImage == version && Settings.now.arrowColor == 0xFFF062A8.toInt() && Settings.now.look == Look.PAPIER && Settings.now.theme == Theme.DAY)
            ui { Settings.update { it.copy(look = Look.NOVA, theme = Theme.NIGHT) } }
            for (t in fr.ynosnava.nova.ui.Tab.entries) { ui { vm.home(); if (t.name == "TRANSIT") Settings.update { it.copy(swaps = SwapRules(mapOf(LegKind.BUS to LegKind.BIKE), 0, 60)) }; vm.settings(t) }; Thread.sleep(1500); shot("15-reglages-${t.name}") }
            // Un trajet de banlieue où le bus est de rigueur : il doit devenir un vélo.
            ui { vm.home(); vm.pickMode(TravelMode.TRANSIT); Settings.update { it.copy(mode = TravelMode.TRANSIT) }; vm.go(Place("Rungis", "94150", LatLon(48.7480, 2.3520))) }
            until("trajets", 90) { !vm.journeys.value.isNullOrEmpty() && !vm.journeys.busy }
            val auto = vm.journeys.value!!
            android.util.Log.i("Nova", "auto : " + auto.joinToString(" | ") { x -> x.legs.joinToString(">") { it.kind.name + it.line } + " avant=" + x.before?.legs?.joinToString(">") { it.kind.name + it.line } })
            assertTrue("aucun remplacement", auto.any { it.before != null })
            Thread.sleep(4000); shot("16-auto")
            ui { vm.openJourney(auto.first { it.before != null }) }; Thread.sleep(3000); shot("17-auto-detail")
            ui { vm.restore() }; assertTrue(vm.journey!!.legs.any { it.kind == LegKind.BUS })
            Settings.update { it.copy(swaps = SwapRules()) }
        }
    }

    @Test fun relaisMuet() = runBlocking {
        Settings.update { it.copy(relay = "https://github.com/YnosNava/Nova-Maps", relayPass = "x") }
        val r = Repository.testRelay()
        assertTrue(r, r.contains("page web"))
        val j = Repository.journeys(LatLon(48.8020, 2.3290), LatLon(48.8583, 2.2945), Instant.now(), false, false)
        Settings.update { it.copy(relay = "", relayPass = "") }
        assertTrue("Transitous prend la relève", j.isNotEmpty())
    }

    @Test fun national() = runBlocking {
        val j = Repository.journeys(LatLon(48.8443, 2.3744), LatLon(45.7606, 4.8596), java.time.LocalDate.now().plusDays(1).atTime(9, 0).atZone(java.time.ZoneId.of("Europe/Paris")).toInstant(), arriveBy = false, bike = false)
        assertTrue(j.any { x -> x.legs.any { it.kind == LegKind.TRAIN } })
        assertTrue(Repository.stations().size > 5000)
        val sans = Repository.routes(LatLon(48.8, 2.33), LatLon(47.322, 5.0415), TravelMode.CAR, RouteOptions(avoidTolls = true)).first()
        assertTrue(sans.tolls.isEmpty())
    }
}
