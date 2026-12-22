package fr.ynosnava.nova.car

import android.content.Intent
import android.content.pm.ApplicationInfo
import androidx.car.app.CarAppService
import androidx.car.app.CarContext
import androidx.car.app.Screen
import androidx.car.app.Session
import androidx.car.app.SessionInfo
import androidx.car.app.validation.HostValidator
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import fr.ynosnava.nova.nav.LocationSource
import fr.ynosnava.nova.nav.NavSession

/** L'entrée d'Android Auto… et de fair-auto, qui parle le même langage. */
class NovaCarService : CarAppService() {
    /**
     * Les hôtes de Google, reconnus par leur signature, et tout hôte qui détient la permission
     * TEMPLATE_RENDERER, comme fair-auto : la bibliothèque 1.7 vérifie cette permission d'elle-même.
     */
    override fun createHostValidator(): HostValidator =
        if (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0) HostValidator.ALLOW_ALL_HOSTS_VALIDATOR
        else HostValidator.Builder(applicationContext).addAllowedHosts(androidx.car.app.R.array.hosts_allowlist_sample).build()

    override fun onCreateSession(sessionInfo: SessionInfo): Session = NovaCarSession()
}

class NovaCarSession : Session() {
    lateinit var renderer: CarRenderer
        private set

    override fun onCreateScreen(intent: Intent): Screen {
        renderer = CarRenderer(carContext, lifecycle)
        lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) = LocationSource.start("car")
            override fun onStop(owner: LifecycleOwner) = LocationSource.stop("car")
        })
        return DriveScreen(carContext, renderer).also { it.open(intent) }
    }

    override fun onNewIntent(intent: Intent) {
        (carContext.getCarService(androidx.car.app.ScreenManager::class.java).top as? DriveScreen)?.open(intent)
    }

    override fun onCarConfigurationChanged(newConfiguration: android.content.res.Configuration) = renderer.refreshTheme()
}
