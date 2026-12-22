package fr.ynosnava.nova

import android.app.Application
import fr.ynosnava.nova.data.Repository
import fr.ynosnava.nova.data.Settings
import fr.ynosnava.nova.nav.LocationSource
import fr.ynosnava.nova.nav.NavSession
import org.maplibre.android.MapLibre

class NovaApp : Application() {
    override fun onCreate() {
        super.onCreate()
        MapLibre.getInstance(this)
        Settings.init(this)
        Repository.init(this)
        LocationSource.init(this)
        NavSession.init(this)
    }
}
