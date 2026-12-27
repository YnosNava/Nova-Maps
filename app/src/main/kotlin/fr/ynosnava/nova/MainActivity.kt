package fr.ynosnava.nova

import android.Manifest
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalConfiguration
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import fr.ynosnava.nova.core.LatLon
import fr.ynosnava.nova.core.Skin
import fr.ynosnava.nova.data.Settings
import fr.ynosnava.nova.data.Theme
import fr.ynosnava.nova.ui.Nova
import fr.ynosnava.nova.data.Updater
import fr.ynosnava.nova.nav.LocationSource
import fr.ynosnava.nova.ui.NovaRoot
import fr.ynosnava.nova.ui.NovaTheme
import fr.ynosnava.nova.ui.NovaViewModel

class MainActivity : ComponentActivity() {
    val vm: NovaViewModel by viewModels()
    private val ask = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { LocationSource.start("phone") }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(SystemBarStyle.dark(0), SystemBarStyle.dark(0))
        super.onCreate(savedInstanceState)
        setContent {
            val prefs by Settings.prefs.collectAsStateWithLifecycle()
            val dark = LocalConfiguration.current.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK == android.content.res.Configuration.UI_MODE_NIGHT_YES
            Nova.wear(prefs.skin(when (prefs.theme) { Theme.NIGHT -> true; Theme.DAY -> false; Theme.AUTO -> dark }))
            val light = Nova.skin.light
            // L'heure et la batterie s'écrivent en sombre sur un thème clair.
            LaunchedEffect(light) { val s = if (light) SystemBarStyle.light(0, 0) else SystemBarStyle.dark(0); enableEdgeToEdge(s, s) }
            NovaTheme { NovaRoot(vm) }
        }
        if (savedInstanceState == null) {
            if (!LocationSource.allowed()) ask.launch(
                buildList { add(Manifest.permission.ACCESS_FINE_LOCATION); add(Manifest.permission.ACCESS_COARSE_LOCATION); if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS) }.toTypedArray(),
            )
            open(intent)
        }
    }

    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); open(intent) }

    /** Une adresse envoyée par une autre appli : geo:48.85,2.35 ou geo:0,0?q=… */
    private fun open(intent: Intent?) {
        val uri = intent?.data?.takeIf { it.scheme == "geo" } ?: return
        val body = uri.schemeSpecificPart
        val c = body.substringBefore('?').substringBefore(';').split(',').mapNotNull { it.toDoubleOrNull() }
        val q = body.substringAfter("q=", "").substringBefore('&').replace('+', ' ')
        val inQuery = q.substringBefore('(').split(',').mapNotNull { it.trim().toDoubleOrNull() }
        when {
            inQuery.size == 2 -> vm.pick(LatLon(inQuery[0], inQuery[1]))
            q.isNotBlank() -> { vm.searchFor(fr.ynosnava.nova.ui.Target.TO); vm.type(q) }
            c.size >= 2 && (c[0] != 0.0 || c[1] != 0.0) -> vm.pick(LatLon(c[0], c[1]))
        }
    }

    override fun onStart() { super.onStart(); LocationSource.start("phone"); fr.ynosnava.nova.nav.ShareSession.resume(); Updater.resume(); Updater.checkQuietly() }
    override fun onStop() { LocationSource.stop("phone"); super.onStop() }
}
