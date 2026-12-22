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
import fr.ynosnava.nova.core.LatLon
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
        setContent { NovaTheme { NovaRoot(vm) } }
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

    override fun onStart() { super.onStart(); LocationSource.start("phone"); Updater.resume(); Updater.checkQuietly() }
    override fun onStop() { LocationSource.stop("phone"); super.onStop() }
}
