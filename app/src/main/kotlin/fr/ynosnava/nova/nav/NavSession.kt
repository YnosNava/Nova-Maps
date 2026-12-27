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
    /** Les étapes qui restent à atteindre, dans l'ordre. */
    val stops: List<Place> = emptyList(),
)

/** Rouler sans itinéraire : la limitation et les zones radar, comme en trajet. */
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

    fun start(planned: Route, destination: Place, stops: List<Place> = emptyList()) {
        // On part maintenant, quelle que soit l'heure essayée pendant la préparation.
        val route = Traffic.at(planned, java.time.Instant.now())
        reroute?.cancel()
        retryAt = 0
        LocationSource.start("nav")
        follow(route, destination, emptyList(), stops)
        Settings.remember(destination)
        // Android 14 refuse un service de position lancé depuis l'arrière-plan ; le guidage continue sans lui.
        runCatching { NavService.start(app) }.onFailure { Log.w("Nova", "Service de guidage refusé : ${it.message}") }
        LocationSource.fix.value?.let(::onFix)
    }

    private fun follow(route: Route, destination: Place, hazards: List<Hazard>, stops: List<Place>) {
        navigator = Navigator(route, hazards)
        nav.value = NavState(route, destination, hazards, null, nav.value?.speed ?: 0.0, stops = stops)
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
        // Une étape compte comme atteinte dès qu'on s'en approche : on se gare rarement à la porte même.
        val next = s.stops.firstOrNull()
        val mark = s.route.stops.getOrNull(s.route.stops.size - s.stops.size)
        val reached = next != null && (mark != null && g.along >= mark - 15 || distance(fix.at, next.at) < if (s.route.mode == TravelMode.CAR) 60 else 25)
        nav.value = s.copy(guidance = g, speed = fix.speed, stops = if (reached) s.stops.drop(1) else s.stops)
        if (g.announce != null && Settings.now.voice) (voice ?: Voice(app).also { voice = it }).say(g.announce!!)
        if (g.offRoute && reroute?.isActive != true && System.currentTimeMillis() > retryAt) recalculate(fix)
    }

    private fun recalculate(fix: Fix) {
        val s = nav.value ?: return
        reroute = scope.launch {
            nav.value = nav.value?.copy(rerouting = true, problem = null)
            Repository.attempt { Repository.routes(fix.at, s.destination.at, s.route.mode, Settings.now.options, fix.bearing, via = s.stops).first() }
                .onSuccess { if (nav.value != null) { follow(it, s.destination, emptyList(), s.stops); LocationSource.fix.value?.let { f -> navigator?.let { n -> nav.value = nav.value?.copy(guidance = n.update(f)) } } } }
                .onFailure { e -> nav.value = nav.value?.copy(rerouting = false, problem = Repository.explain(e)); retryAt = System.currentTimeMillis() + 10_000 }
        }
    }

    /** Change les étapes ou l'arrivée en route. [points] : tout ce qui reste, l'arrivée en dernier. */
    fun revise(points: List<Place>) {
        val s = nav.value ?: return
        val fix = LocationSource.fix.value ?: return
        if (points.isEmpty() || points == s.stops + s.destination) return
        reroute?.cancel()
        reroute = scope.launch {
            // En cas d'échec, l'ancien trajet reste valable.
            nav.value = nav.value?.copy(rerouting = true, problem = null)
            Repository.attempt { Repository.routes(fix.at, points.last().at, s.route.mode, Settings.now.options, fix.bearing, via = points.dropLast(1)).first() }
                .onSuccess { if (nav.value != null) { follow(it, points.last(), emptyList(), points.dropLast(1)); LocationSource.fix.value?.let(::onFix) } }
                .onFailure { e -> nav.value = nav.value?.copy(rerouting = false, problem = Repository.explain(e)); delay(4000); nav.value = nav.value?.copy(problem = null) }
        }
    }

    /** Les autres façons d'arriver, depuis ici. L'itinéraire suivi n'y est pas. */
    suspend fun others(): List<Route> {
        val s = nav.value ?: return emptyList()
        val fix = LocationSource.fix.value ?: return emptyList()
        val o = Settings.now.options
        suspend fun ask(x: RouteOptions, n: Int) = Repository.routes(fix.at, s.destination.at, s.route.mode, x, fix.bearing, n, s.stops)
        val found = ask(o, 2).toMutableList()
        // Le serveur en donne peu avec des étapes ou sur un court trajet : on varie alors les règles.
        if (s.route.mode == TravelMode.CAR && found.count { !it.follows(s.route) } < 2) for (x in listOf(o.copy(avoidTolls = true), o.copy(avoidHighways = true))) {
            if (x != o) Repository.attempt { ask(x, 0) }.onSuccess { found += it }
        }
        val kept = ArrayList<Route>()
        for (r in found) if (!r.follows(s.route) && kept.none { r.follows(it) }) kept += r
        return kept.sortedBy { it.duration }.take(3)
    }

    /** Change d'itinéraire en route, sans toucher à l'arrivée ni aux étapes. */
    fun take(route: Route) {
        val s = nav.value ?: return
        reroute?.cancel()
        follow(route, s.destination, emptyList(), s.stops)
        LocationSource.fix.value?.let(::onFix)
    }

    /** Glisse une étape là où elle rallonge le moins le trajet. */
    fun addStop(p: Place) {
        val s = nav.value ?: return
        val here = LocationSource.fix.value?.at ?: return
        val rest = s.stops + s.destination
        val i = Stops.bestIndex(listOf(here) + rest.map { it.at }, p.at) - 1
        revise(rest.toMutableList().apply { add(i, p) })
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
                val here = Repository.attempt { Repository.here(fix.at, heading) }.getOrNull()
                val radars = Repository.attempt { Repository.radars() }.getOrNull().orEmpty()
                // Sans savoir sur quelle route on roule, mieux vaut se taire que d'alerter à tort.
                free.value = free.value.copy(limit = here?.limit ?: free.value.limit, inZone = here != null && Radars.around(fix.at, heading, here.roads, radars))
                delay(10)
            }
        }
    }
}
