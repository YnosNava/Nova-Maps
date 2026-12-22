package fr.ynosnava.nova.nav

import android.content.Context
import android.util.Log
import fr.ynosnava.nova.core.*
import fr.ynosnava.nova.data.Repository
import fr.ynosnava.nova.data.Settings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import kotlin.math.abs

data class NavState(
    val route: Route,
    val destination: Place,
    val hazards: List<Hazard>,
    val guidance: Guidance?,
    val speed: Double = 0.0,
    val rerouting: Boolean = false,
    val problem: String? = null,
)

/** Rouler sans itinéraire : la limitation et les zones de danger, comme en trajet. */
data class FreeDrive(val limit: Int = 0, val inZone: Boolean = false, val speed: Double = 0.0)

/** Le trajet en cours. Unique : le téléphone et la voiture montrent la même chose. */
object NavSession {
    private lateinit var app: Context
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val nav = MutableStateFlow<NavState?>(null)
    private val free = MutableStateFlow(FreeDrive())
    val state: StateFlow<NavState?> get() = nav
    val freeDrive: StateFlow<FreeDrive> get() = free

    private var navigator: Navigator? = null
    private var voice: Voice? = null
    private var reroute: Job? = null
    private var retryAt = 0L
    private var limitJob: Job? = null
    private var limitAsked: Pair<LatLon, Long>? = null
    private var limitHeading = 0.0

    fun init(context: Context) {
        app = context.applicationContext
        scope.launch { LocationSource.fix.filterNotNull().collect(::onFix) }
    }

    fun start(route: Route, destination: Place) {
        reroute?.cancel()
        retryAt = 0
        LocationSource.start("nav")
        follow(route, destination, emptyList())
        Settings.remember(destination)
        // Android 14 refuse un service de position lancé depuis l'arrière-plan ; le guidage continue sans lui.
        runCatching { NavService.start(app) }.onFailure { Log.w("Nova", "Service de guidage refusé : ${it.message}") }
        LocationSource.fix.value?.let(::onFix)
    }

    private fun follow(route: Route, destination: Place, hazards: List<Hazard>) {
        navigator = Navigator(route, hazards)
        nav.value = NavState(route, destination, hazards, null, nav.value?.speed ?: 0.0)
        scope.launch {
            val found = Repository.attempt { Repository.hazards(route) }.getOrNull().orEmpty()
            val s = nav.value
            if (found.isNotEmpty() && s != null && s.route === route) {
                navigator = Navigator(route, found)
                nav.value = s.copy(hazards = found)
            }
        }
    }

    fun stop() {
        reroute?.cancel()
        navigator = null
        nav.value = null
        voice?.close(); voice = null
        LocationSource.stop("nav")
        NavService.stop(app)
    }

    private fun onFix(fix: Fix) {
        val n = navigator
        val s = nav.value
        if (n == null || s == null) { drive(fix); return }
        val g = n.update(fix)
        nav.value = s.copy(guidance = g, speed = fix.speed)
        if (g.announce != null && Settings.now.voice) (voice ?: Voice(app).also { voice = it }).say(g.announce!!)
        if (g.offRoute && reroute?.isActive != true && System.currentTimeMillis() > retryAt) recalculate(fix)
    }

    private fun recalculate(fix: Fix) {
        val s = nav.value ?: return
        reroute = scope.launch {
            nav.value = nav.value?.copy(rerouting = true, problem = null)
            Repository.attempt { Repository.routes(fix.at, s.destination.at, s.route.mode, Settings.now.options, fix.bearing).first() }
                .onSuccess { if (nav.value != null) { follow(it, s.destination, emptyList()); LocationSource.fix.value?.let { f -> navigator?.let { n -> nav.value = nav.value?.copy(guidance = n.update(f)) } } } }
                .onFailure { e -> nav.value = nav.value?.copy(rerouting = false, problem = Repository.explain(e)); retryAt = System.currentTimeMillis() + 10_000 }
        }
    }

    /** Hors trajet, la limitation se demande au serveur, avec parcimonie : tous les 200 m ou à chaque virage. */
    private fun drive(fix: Fix) {
        val driving = fix.speed > 6
        val now = System.currentTimeMillis()
        val heading = fix.bearing
        val last = limitAsked
        if (!driving || heading == null) {
            free.value = free.value.copy(speed = fix.speed, limit = if (last != null && now - last.second < 120_000) free.value.limit else 0)
            return
        }
        free.value = free.value.copy(speed = fix.speed)
        val due = last == null || (now - last.second > 6000 && (distance(last.first, fix.at) > 200 || bearingGap(heading, limitHeading) > 40))
        if (due && limitJob?.isActive != true) {
            limitAsked = fix.at to now
            limitHeading = heading
            limitJob = scope.launch {
                Repository.attempt { Repository.speedLimit(fix.at, heading) }.onSuccess { free.value = free.value.copy(limit = it) }
                val radars = Repository.attempt { Repository.radars() }.getOrNull().orEmpty()
                val near = radars.filter { abs(it.at.lat - fix.at.lat) < 0.05 && abs(it.at.lon - fix.at.lon) < 0.07 }
                free.value = free.value.copy(inZone = near.map(Radars::zone).any { distance(it.center, fix.at) < it.radius })
                delay(10)
            }
        }
    }
}
