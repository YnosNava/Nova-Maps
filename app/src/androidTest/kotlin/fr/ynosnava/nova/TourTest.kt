package fr.ynosnava.nova

import android.Manifest
import android.graphics.Bitmap
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import fr.ynosnava.nova.core.*
import fr.ynosnava.nova.data.Repository
import fr.ynosnava.nova.data.Settings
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
            Thread.sleep(20_000); shot("01-accueil")

            ui { vm.searchFor(fr.ynosnava.nova.ui.Target.TO); vm.type("gare de lyon paris") }
            until("recherche") { !vm.results.value.isNullOrEmpty() }; Thread.sleep(1500); shot("02-recherche")

            // Voiture, vers Dijon : autoroute, péages, voies.
            ui { vm.choose(Place("Dijon", "21000", LatLon(47.3220, 5.0415))) }
            until("itinéraire voiture") { !vm.routes.value.isNullOrEmpty() }
            until("durées", 90) { vm.durations.containsKey(TravelMode.TRANSIT) }
            Thread.sleep(6000); shot("03-voiture")
            ui { vm.start() }
            until("zones de danger", 60) { NavSession.state.value?.hazards?.isNotEmpty() == true }
            val r = NavSession.state.value!!.route
            drive(r, 0.0, 60.0, 8.0); Thread.sleep(3000); shot("04-guidage-ville")
            // Approche d'une bifurcation d'autoroute avec voies.
            val split = r.steps.first { s -> s.sign?.isMotorway == true && r.lanes.any { it.along > s.along - 700 && it.along <= s.along + 30 } }
            val lane = r.lanes.last { it.along <= split.along + 30 }.along
            drive(r, lane - 420, lane - 300, 25.0); Thread.sleep(6000); shot("05-voies")
            val t = r.tolls.first(); drive(r, t - 1300, t - 1200, 33.0); Thread.sleep(6000); shot("06-peage")
            val h = NavSession.state.value!!.hazards.first { it.start > 3000 }; drive(r, h.start - 500, h.start - 400, 33.0); Thread.sleep(6000); shot("07-zone")
            assertTrue(NavSession.state.value!!.guidance!!.hazard != null)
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
            until("arrêts") { !vm.stops.value.isNullOrEmpty() }
            ui { vm.openStop(vm.stops.value!!.maxBy { it.kinds.size }) }
            until("horaires") { !vm.departures.value.isNullOrEmpty() }; Thread.sleep(1000); shot("12-horaires")
            ui { vm.openTrip(vm.departures.value!!.first()) }
            until("arrêts de la ligne") { vm.trip.value != null }; Thread.sleep(1000); shot("13-ligne")
            ui { vm.home(); vm.open(Screen.TRAFFIC) }; Thread.sleep(1500); shot("14-trafic")
            ui { vm.home(); vm.open(Screen.SETTINGS) }; Thread.sleep(1500); shot("15-reglages")
        }
    }

    @Test fun national() = runBlocking {
        val j = Repository.journeys(LatLon(48.8443, 2.3744), LatLon(45.7606, 4.8596), Instant.now(), arriveBy = false, bike = false)
        assertTrue(j.any { x -> x.legs.any { it.kind == LegKind.TRAIN } })
        assertTrue(Repository.stations(LatLon(48.80, 2.33), 15, Fuel.GPL).isNotEmpty())
        val sans = Repository.routes(LatLon(48.8, 2.33), LatLon(47.322, 5.0415), TravelMode.CAR, RouteOptions(avoidTolls = true)).first()
        assertTrue(sans.tolls.isEmpty())
    }
}
