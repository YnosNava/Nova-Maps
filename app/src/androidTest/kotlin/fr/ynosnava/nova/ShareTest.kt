package fr.ynosnava.nova

import android.Manifest
import android.graphics.Bitmap
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import fr.ynosnava.nova.core.*
import fr.ynosnava.nova.data.Repository
import fr.ynosnava.nova.map.Cursor
import fr.ynosnava.nova.nav.LocationSource
import fr.ynosnava.nova.nav.NavSession
import fr.ynosnava.nova.nav.ShareService
import fr.ynosnava.nova.nav.ShareSession
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.net.ServerSocket
import java.time.LocalDate
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread

/** Le partage de position et l'heure de départ, sur un vrai Android. */
@RunWith(AndroidJUnit4::class)
class ShareTest {
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val out = File(inst.targetContext.getExternalFilesDir(null), "tour").apply { mkdirs() }
    private val paris = LatLon(48.8020, 2.3290)
    private fun shot(name: String) { inst.uiAutomation.takeScreenshot()?.let { b -> File(out, "$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) } } }
    private fun ui(block: () -> Unit) = inst.runOnMainSync(block)
    private fun until(what: String, seconds: Int = 60, ok: () -> Boolean) {
        repeat(seconds * 4) { var v = false; ui { v = ok() }; if (v) return; Thread.sleep(250) }
        shot("echec-partage"); assertTrue("Attente vaine : $what", false)
    }

    /** Tient le rôle de partage.php : garde ce qu'il reçoit. */
    private class Server : AutoCloseable {
        val got = CopyOnWriteArrayList<Triple<String, String, String?>>()
        @Volatile var down = false
        private val socket = ServerSocket(0)
        val url = "http://127.0.0.1:${socket.localPort}"
        init {
            thread(isDaemon = true) {
                while (!socket.isClosed) runCatching {
                    socket.accept().use { c ->
                        val i = c.getInputStream().buffered()
                        fun line(): String { val b = StringBuilder(); while (true) { val x = i.read(); if (x < 0 || x == 10) break; if (x != 13) b.append(x.toChar()) }; return b.toString() }
                        val query = line().split(' ')[1].substringAfter('?')
                        var size = 0; var token: String? = null
                        while (true) { val h = line(); if (h.isEmpty()) break; if (h.startsWith("content-length", true)) size = h.substringAfter(':').trim().toInt(); if (h.startsWith("x-nova-jeton", true)) token = h.substringAfter(':').trim() }
                        val body = ByteArray(size).also { var n = 0; while (n < size) n += i.read(it, n, size - n) }
                        val action = query.substringAfter("a=").substringBefore('&')
                        if (!down) got += Triple(action, String(body), token)
                        val text = when (action) { "creer" -> "{\"id\":\"abcdefghijklmnop\",\"jeton\":\"secret\"}"; "stop" -> "{\"fini\":true}"; else -> "{\"ok\":true}" }
                        c.getOutputStream().write("HTTP/1.1 ${if (down) "500 Non" else "200 OK"}\r\nContent-Length: ${text.length}\r\nConnection: close\r\n\r\n$text".toByteArray())
                    }
                }
            }
        }
        fun last(kind: String) = got.lastOrNull { it.first == kind }?.second
        fun count(kind: String) = got.count { it.first == kind }
        override fun close() = socket.close()
    }

    @Test fun partage() {
        for (p in listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.POST_NOTIFICATIONS)) inst.uiAutomation.grantRuntimePermission(inst.targetContext.packageName, p)
        LocationSource.simulated = true
        val server = Server(); val site = Repository.site; Repository.site = server.url
        try {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                lateinit var act: MainActivity
                scenario.onActivity { act = it }
                val vm = act.vm
                ui { vm.home(); LocationSource.push(Fix(paris, 0.0, null, 5.0, System.currentTimeMillis())) }
                Thread.sleep(4000); shot("60-bouton")
                ui { vm.sharing = true }; Thread.sleep(1500); shot("61-partager")
                ui { fr.ynosnava.nova.ui.ShareForm.advanced = true }; Thread.sleep(1500); shot("61b-avance")
                ui { fr.ynosnava.nova.ui.ShareForm.until = true }; Thread.sleep(1500); shot("61c-date")
                ui { fr.ynosnava.nova.ui.ShareForm.advanced = false; fr.ynosnava.nova.ui.ShareForm.until = false }
                // Vos lieux : l'ancienne maison est reprise, on en ajoute, renomme, retire.
                ui {
                    vm.sharing = false; val st = act.getSharedPreferences("nova", 0)
                    st.edit().remove("places").putString("home", "48.80\t2.32\tMaison\t1 rue du Bac").commit(); fr.ynosnava.nova.data.Settings.init(act)
                    vm.open(fr.ynosnava.nova.ui.Screen.PLACES); vm.edit(fr.ynosnava.nova.ui.Draft())
                }
                fun saved() = fr.ynosnava.nova.data.Settings.now.places.map { it.name to it.detail }
                Thread.sleep(1500); shot("69-nouveau-lieu")
                // Une adresse complète s'enregistre d'un coup ; sans ville, on demande d'abord.
                ui { vm.savePlace("Levant M. Perey", "15 avenue laplace arcueil") }; until("adresse sûre") { vm.draft == null }
                ui { assertEquals("Levant M. Perey" to "15 Avenue Laplace, 94110 Arcueil", saved().last()); vm.edit(fr.ynosnava.nova.ui.Draft()); vm.savePlace("La gare", "12 rue de la gare") }
                until("adresse à confirmer") { vm.located.value != null }; Thread.sleep(800); shot("69b-a-confirmer")
                ui { assertEquals(2, saved().size); vm.savePlace("La gare", "12 rue de la gare"); assertEquals(3, saved().size); fr.ynosnava.nova.data.Settings.init(act); assertEquals(listOf("Maison", "Levant M. Perey", "La gare"), saved().map { it.first }) }
                Thread.sleep(1000); shot("70-lieux")
                ui { vm.edit(fr.ynosnava.nova.ui.Draft(fr.ynosnava.nova.data.Settings.now.places[0], 0)) }; Thread.sleep(1000); shot("70b-modifier")
                ui { vm.savePlace("Chez moi", "1 rue du Bac"); assertEquals("Chez moi" to "1 rue du Bac", saved()[0]); vm.removePlace(2); assertEquals(2, saved().size); vm.home() }
                Thread.sleep(1500); shot("71-accueil-lieux")
                // Les lieux par genre : rien sur la carte avant la recherche, plus rien après.
                val map = fr.ynosnava.nova.map.NovaMapDebug.last!!
                ui { vm.searchFor(fr.ynosnava.nova.ui.Target.TO) }; Thread.sleep(1500); shot("72-genres")
                ui { vm.type("piscine") }; Thread.sleep(3000); shot("73-piscine")
                ui { vm.explore(Genre.POOL) }; until("piscines") { !vm.found.value.isNullOrEmpty() }
                ui { val l = vm.found.value!!; assertTrue("${l.map { it.name }}", l.count { it.name.contains("piscine", true) } >= 2) }; Thread.sleep(3500); shot("74-piscines")
                ui { vm.closeResults(); assertTrue(vm.screen == fr.ynosnava.nova.ui.Screen.MAP) }
                ui { vm.searchFor(fr.ynosnava.nova.ui.Target.TO); vm.explore(Genre.RESTAURANT) }; until("restaurants") { !vm.found.value.isNullOrEmpty() }; ui { vm.pointed = 1 }; Thread.sleep(3500); shot("75-restaurants")
                // Un lieu trouvé sur la carte s'enregistre : seul le nom est demandé.
                ui { vm.edit(fr.ynosnava.nova.ui.Draft(vm.found.value!![1].copy(note = ""))) }; Thread.sleep(1000); shot("75b-enregistrer")
                ui { val p = vm.found.value!![1]; vm.savePlace("Notre table", ""); assertTrue(saved().last().let { it.first == "Notre table" && it.second.startsWith(p.name) }); assertTrue(vm.screen == fr.ynosnava.nova.ui.Screen.RESULTS) }; Thread.sleep(1000); shot("75c-enregistre")
                ui { vm.removePlace(2) }
                ui { val c = map.map!!.cameraPosition.target!!; vm.searchHere(offset(LatLon(c.latitude, c.longitude), 900.0, 225.0) to offset(LatLon(c.latitude, c.longitude), 900.0, 45.0)) }; until("restaurants ici") { !vm.found.busy && !vm.found.value.isNullOrEmpty() }
                ui { vm.choose(vm.found.value!!.first()); assertEquals("", vm.to!!.note); vm.home() }; Thread.sleep(1500); shot("76-carte-calme")
                // L'heure de départ : demain 18 h coûte plus que demain 4 h.
                ui { vm.sharing = false; vm.pickMode(TravelMode.CAR); vm.go(Place("Porte de Bagnolet", "Paris", LatLon(48.8640, 2.4090))) }
                until("itinéraires") { !vm.routes.value.isNullOrEmpty() }
                fun at(h: Int) = LocalDate.now().plusDays(1).atTime(h, 0).atZone(java.time.ZoneId.systemDefault()).toInstant()
                var night = 0.0; var evening = 0.0
                ui { vm.schedule(at(4), false) }; Thread.sleep(500); ui { night = vm.routes.value!!.first().duration }
                ui { vm.schedule(at(18), false) }; Thread.sleep(3500); ui { evening = vm.routes.value!!.first().let { assertTrue(it.margin > 0 && it.jam > 0); it.duration } }
                assertTrue("nuit $night, soir $evening", evening > night * 1.2); shot("62-depart-18h")
                inst.uiAutomation.executeShellCommand("input swipe 500 2050 500 1500 400").close(); Thread.sleep(2500); shot("63-heures")
                ui { vm.schedule(at(9), true) }; Thread.sleep(1500); ui { val r = vm.routes.value!!.first(); assertEquals(at(9).toEpochMilli() / 1000.0, r.start / 1000.0 + r.duration, 10.0) }; shot("64-arriver-9h")
                // On part maintenant, donc aux durées de maintenant.
                ui { vm.start() }; until("guidage") { NavSession.state.value?.guidance != null }
                val r = NavSession.state.value!!.route
                assertTrue(System.currentTimeMillis() - r.start < 20_000)
                fun fix(d: Double) = ui { LocationSource.push(Fix(r.path.pointAt(d), 14.0, r.path.bearingAt(d), 4.0, System.currentTimeMillis())) }
                fix(300.0); fix(314.0)

                // En trajet, les lieux se cherchent le long de la route.
                ui { vm.searchFor(fr.ynosnava.nova.ui.Target.STOP); vm.explore(Genre.BAKERY) }; until("boulangeries sur la route") { !vm.found.value.isNullOrEmpty() }
                ui { assertTrue(vm.alongRoute); vm.found.value!!.let { l -> assertTrue("${l.map { r.path.project(it.at)!!.offset }}", l.all { r.path.project(it.at)!!.offset < 900 }) } }; Thread.sleep(3500); shot("77-sur-la-route")
                ui { vm.closeResults() }; Thread.sleep(1500)

                val art = Bitmap.createBitmap(300, 200, Bitmap.Config.ARGB_8888).also { it.eraseColor(0xFFE5484D.toInt()) }
                val png = File(act.cacheDir, "p.png").also { f -> f.outputStream().use { art.compress(Bitmap.CompressFormat.PNG, 100, it) } }
                Cursor.import(act, android.net.Uri.fromFile(png), Cursor.SHARE)
                runBlocking { ShareSession.start(System.currentTimeMillis() + 900_000, 15, true) }
                until("premier envoi") { server.count("pos") >= 1 }
                val s = ShareSession.state.value!!
                val pos = JSONObject(Sharing.open(s.key, Sharing.POS, server.last("pos")!!)); val back = JSONObject(Sharing.open(s.key, Sharing.BACK, server.last("fond")!!))
                assertTrue("$pos", pos.getInt("l") in 250..400 && pos.getDouble("v") == 14.0 && pos.getInt("s") > 60)
                assertTrue(back.getString("z") == "Porte de Bagnolet" && back.getInt("n") == 15 && back.getString("r").length > 40 && back.getString("i").length > 60)
                assertTrue("le jeton part, pas la clé", server.got.all { it.first == "creer" || it.third == "secret" } && server.got.none { s.key in it.second })
                Thread.sleep(1500); shot("65-trajet-partage")
                ui { vm.sharing = true }; Thread.sleep(1500); shot("66-panneau-partage")
                val n = server.count("pos"); fix(700.0); until("envoi suivant", 25) { server.count("pos") > n }
                assertEquals("le fond ne repart pas", 1, server.count("fond"))
                // Une panne du serveur se voit, puis passe.
                server.down = true; until("panne dite", 25) { ShareSession.status.value.problem != null }; server.down = false
                until("reprise", 25) { ShareSession.status.value.problem == null }
                // Un rythme lent : le GPS dort entre deux envois.
                runBlocking { ShareSession.change(System.currentTimeMillis() + 7_200_000, 900, false) }
                until("nouveau rythme", 20) { server.last("fond")?.let { JSONObject(Sharing.open(s.key, Sharing.BACK, it)).getInt("n") } == 900 }
                until("GPS au repos", 60) { !LocationSource.usedBy("share") }
                assertTrue(ShareService.running && ShareSession.state.value!!.id == s.id)
                ui { NavSession.stop(); vm.home() }; Thread.sleep(3000); shot("67-accueil-partage")
                ui { ShareSession.stop() }; until("arrêt") { server.count("stop") == 1 && !ShareService.running && ShareSession.state.value == null }
                shot("68-fin")
            }
        } finally { ui { NavSession.stop(); ShareSession.stop() }; Repository.site = site; server.close() }
    }
}
