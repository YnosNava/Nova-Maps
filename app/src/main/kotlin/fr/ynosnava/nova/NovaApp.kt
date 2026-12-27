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
        androidx.core.content.res.ResourcesCompat.getFont(this, R.font.inter_semibold)?.let { fr.ynosnava.nova.map.Icons.face = it }
        Settings.init(this)
        Repository.init(this)
        fr.ynosnava.nova.data.Updater.init(this)
        fr.ynosnava.nova.data.Updater.clean()
        LocationSource.init(this)
        NavSession.init(this)
        fr.ynosnava.nova.nav.ShareSession.init(this)
    }
}
