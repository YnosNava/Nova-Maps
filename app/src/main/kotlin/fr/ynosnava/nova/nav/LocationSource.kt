package fr.ynosnava.nova.nav

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Looper
import fr.ynosnava.nova.core.Fix
import fr.ynosnava.nova.core.LatLon
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Le GPS du téléphone, lu directement auprès d'Android : aucun service Google. */
object LocationSource : LocationListener {
    private lateinit var app: Context
    private val manager by lazy { app.getSystemService(LocationManager::class.java) }
    private val users = HashSet<String>()
    private var running = false
    private var lastGps = 0L
    /** Pendant les essais, seul [push] parle : le GPS de l'émulateur se croit en Californie. */
    var simulated = false
    private val flow = MutableStateFlow<Fix?>(null)
    val fix: StateFlow<Fix?> get() = flow

    fun init(context: Context) { app = context.applicationContext }

    fun allowed(): Boolean = app.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
        app.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    /** À appeler depuis le fil principal. Chaque écran s'annonce ; le GPS s'éteint quand plus personne n'écoute. */
    @SuppressLint("MissingPermission")
    fun start(user: String) {
        users += user
        if (running || !allowed()) return
        running = true
        val available = manager.allProviders
        for (p in listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)) {
            if (p !in available) continue
            runCatching {
                manager.getLastKnownLocation(p)?.takeIf { flow.value == null && System.currentTimeMillis() - it.time < 600_000 }?.let(::publish)
                manager.requestLocationUpdates(p, 1000L, 0f, this, Looper.getMainLooper())
            }
        }
    }

    fun usedBy(user: String) = user in users

    fun stop(user: String) {
        users -= user
        if (users.isEmpty() && running) { running = false; manager.removeUpdates(this) }
    }

    override fun onLocationChanged(location: Location) {
        val now = System.currentTimeMillis()
        if (location.provider == LocationManager.GPS_PROVIDER) lastGps = now
        // Le réseau ne sert qu'en attendant le premier signal des satellites.
        else if (now - lastGps < 15_000) return
        publish(location)
    }

    private fun publish(l: Location) {
        if (simulated) return
        val speed = if (l.hasSpeed()) l.speed.toDouble() else 0.0
        push(Fix(LatLon(l.latitude, l.longitude), if (speed < 0.6) 0.0 else speed, if (l.hasBearing() && speed > 1.2) l.bearing.toDouble() else null, if (l.hasAccuracy()) l.accuracy.toDouble() else 30.0, l.time))
    }

    /** Entrée commune, aussi utilisée par les essais pour simuler un trajet. */
    fun push(fix: Fix) { flow.value = fix }

    override fun onProviderEnabled(provider: String) = Unit
    override fun onProviderDisabled(provider: String) = Unit
    @Deprecated("Requis par les anciennes versions d'Android")
    override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
}
