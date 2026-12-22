package fr.ynosnava.nova

import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import fr.ynosnava.nova.core.Release
import fr.ynosnava.nova.data.Repository
import fr.ynosnava.nova.data.Settings
import fr.ynosnava.nova.data.Updater
import fr.ynosnava.nova.ui.Tab
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** La mise à jour de bout en bout. [remplace] ferme l'appli : tour.sh le lance à part. */
@RunWith(AndroidJUnit4::class)
class UpdateTest {
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val out = File(inst.targetContext.getExternalFilesDir(null), "tour").apply { mkdirs() }
    private fun shot(name: String) { inst.uiAutomation.takeScreenshot()?.let { b -> File(out, "$name.png").outputStream().use { b.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) } } }

    @Test fun telecharge() {
        inst.runOnMainSync { Settings.update { it.copy(autoUpdate = false) } }
        ActivityScenario.launch(MainActivity::class.java).use { s ->
            lateinit var act: MainActivity; s.onActivity { act = it }
            // La vraie liste des versions, obtenue par tour.sh : GitHub bride les demandes anonymes des machines d'essai.
            val list = File(inst.targetContext.getExternalFilesDir(null), "versions.json")
            if (list.exists()) { val r = fr.ynosnava.nova.core.Updates.newer(list.readText(), "0.1.0-alpha")!!; inst.runOnMainSync { Updater.offer(r) } }
            else { inst.runOnMainSync { Updater.check() }; repeat(60) { if (Updater.state.value !is Updater.State.Available) Thread.sleep(500) } }
            val r = (Updater.state.value as Updater.State.Available).release
            assertTrue("empreinte", r.sha256?.length == 64 && r.size > 5_000_000)
            Thread.sleep(1500); shot("31-maj-accueil")
            inst.runOnMainSync { act.vm.settings(Tab.GENERAL) }; Thread.sleep(1500); shot("32-maj-reglages")
            val f = File(inst.targetContext.cacheDir, "essai.apk"); var top = 0f
            runBlocking { Repository.download(r, f) { top = it } }
            assertTrue("taille ${f.length()} sur ${r.size}, $top", f.length() == r.size && top > .9f)
            val bad = runBlocking { Repository.attempt { Repository.download(r.copy(sha256 = "0".repeat(64)), File(inst.targetContext.cacheDir, "faux.apk")) {} } }
            assertTrue("empreinte fausse refusée", bad.isFailure && !File(inst.targetContext.cacheDir, "faux.apk").exists())
        }
    }

    @Test fun remplace() {
        val apk = File(inst.targetContext.getExternalFilesDir(null), "suivante.apk")
        org.junit.Assume.assumeTrue(apk.exists())
        ActivityScenario.launch(MainActivity::class.java)
        Thread.sleep(4000)
        inst.runOnMainSync { Updater.installFile(Release("v9", "", apk.length(), null, ""), apk) }
        // Android demande l'accord la première fois ; ensuite ce processus est remplacé.
        for (i in 1..20) {
            Thread.sleep(1000)
            val root = inst.uiAutomation.rootInActiveWindow ?: continue
            val b = listOf("Update", "Install").firstNotNullOfOrNull { t -> root.findAccessibilityNodeInfosByText(t).firstOrNull { it.isClickable && it.text?.toString().equals(t, true) } }
            if (b != null) { shot("33-maj-accord"); b.performAction(AccessibilityNodeInfo.ACTION_CLICK) }
        }
        android.util.Log.w("Nova", "maj toujours en place : ${Updater.state.value}")
    }
}
