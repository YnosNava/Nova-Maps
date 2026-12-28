package fr.ynosnava.nova.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import fr.ynosnava.nova.core.*
import fr.ynosnava.nova.data.Repository
import fr.ynosnava.nova.data.Settings
import fr.ynosnava.nova.nav.LocationSource
import fr.ynosnava.nova.nav.NavSession
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.Instant

enum class Screen { MAP, SEARCH, RESULTS, PLAN, JOURNEY, AROUND, TRIP, TRAFFIC, SETTINGS, PLACES }
enum class Tab(val label: String) { GENERAL("Général"), LOOK("Apparence"), CAR("Voiture"), TRANSIT("Transports"), SOURCES("Sources") }
enum class Target { FROM, TO, STOP }

/** Un lieu en cours d'enregistrement. [place] : null si son adresse reste à écrire. [index] : celui qu'il remplace, ou -1 pour un nouveau. */
data class Draft(val place: Place? = null, val index: Int = -1)

class Load<T>(val value: T? = null, val error: String? = null, val busy: Boolean = false)

class NovaViewModel : ViewModel() {
    var screen by mutableStateOf(Screen.MAP)
    private val stack = ArrayList<Screen>()

    fun open(s: Screen) { if (s != screen) { stack += screen; screen = s } }
    /** Vrai si l'on a pu reculer d'un écran. */
    fun back(): Boolean {
        val previous = stack.removeLastOrNull() ?: return false
        if (screen == Screen.PLAN) clearPlan()
        val settings = screen == Screen.SETTINGS
        screen = previous
        // De retour des options : le trajet affiché doit les suivre.
        if (settings && previous == Screen.PLAN) refresh()
        return true
    }
    fun home() { stack.clear(); clearPlan(); screen = Screen.MAP }

    var tab by mutableStateOf(Tab.GENERAL)
    fun settings(t: Tab) { tab = t; open(Screen.SETTINGS) }

    // --- Recherche ---
    var target by mutableStateOf(Target.TO)
    var query by mutableStateOf("")
        private set
    var results by mutableStateOf(Load<List<Place>>())
        private set
    private var searching: Job? = null

    fun searchFor(t: Target) { target = t; genre = null; query = ""; results = Load(); open(Screen.SEARCH) }

    fun type(text: String) {
        query = text
        searching?.cancel()
        if (text.trim().length < 2) { results = Load(); return }
        searching = viewModelScope.launch {
            delay(300)
            results = Load(results.value, busy = true)
            Repository.attempt { Repository.search(text.trim(), LocationSource.fix.value?.at) }
                .onSuccess { results = Load(it) }.onFailure { results = Load(error = Repository.explain(it)) }
        }
    }

    // --- Vos lieux ---
    var draft by mutableStateOf<Draft?>(null)
        private set
    /** L'adresse écrite, une fois située. Si elle n'est pas sûre, elle attend votre accord. */
    var located by mutableStateOf(Load<Located>())
        private set
    private var locating: Job? = null

    /** Ouvre la fenêtre d'un lieu : vide, sur un lieu trouvé, ou sur un lieu enregistré. */
    fun edit(d: Draft?) { locating?.cancel(); located = Load(); draft = d }
    /** L'adresse a changé : ce qu'on en savait ne vaut plus. */
    fun retype() { locating?.cancel(); located = Load() }

    fun savePlace(name: String, address: String) {
        val d = draft ?: return
        val old = d.place; val text = address.trim()
        if (old != null && (d.index < 0 || text == old.detail.trim())) {
            val called = name.trim().ifBlank { old.name }
            // Sous un autre nom, l'enseigne reste lisible dans l'adresse.
            val detail = if (d.index >= 0 || called == old.name) old.detail else listOf(old.name, old.detail).filter { it.isNotBlank() }.joinToString(", ")
            return keep(d, Place(called, detail, old.at))
        }
        if (text.length < 3 || located.busy) return
        val found = located.value
        if (found != null) return keep(d, named(name, found.place))
        located = Load(busy = true)
        locating = viewModelScope.launch {
            Repository.attempt { Repository.locate(text, LocationSource.fix.value?.at) }
                .onSuccess { r -> if (r == null) located = Load(error = "Adresse introuvable. Vérifiez le numéro, la rue et la ville.") else if (r.sure) keep(d, named(name, r.place)) else located = Load(r) }
                .onFailure { located = Load(error = Repository.explain(it)) }
        }
    }
    private fun named(name: String, p: Place) = Place(name.trim().ifBlank { p.name }, p.address, p.at)
    private fun keep(d: Draft, p: Place) {
        Settings.update { it.copy(places = if (d.index in it.places.indices) it.places.toMutableList().apply { set(d.index, p) } else it.places + p) }
        edit(null)
    }
    fun removePlace(index: Int) { Settings.update { it.copy(places = it.places.filterIndexed { i, _ -> i != index }) }; edit(null) }

    fun choose(found: Place) {
        val p = found.copy(note = "")
        when (target) {
            Target.FROM -> { from = p; closeSearch(); refresh() }
            Target.TO -> { closeSearch(); go(p) }
            Target.STOP -> { closeSearch(); if (NavSession.state.value != null) NavSession.addStop(p) else addStop(p) }
        }
    }

    private fun closeSearch() { while (screen == Screen.SEARCH || screen == Screen.RESULTS) if (!back()) { screen = Screen.MAP; break } }

    // --- Résultats sur la carte ---
    var found by mutableStateOf(Load<List<Place>>())
        private set
    var pointed by mutableStateOf<Int?>(null)
    /** La carte a bougé depuis la dernière recherche. */
    var mapMoved by mutableStateOf(false)
    /** À cadrer : seulement à l'ouverture. Après « Rechercher ici », la carte ne bouge plus. */
    var toFit by mutableStateOf<List<Place>?>(null)

    fun showOnMap() {
        searching?.cancel()
        val text = query.trim()
        val known = results.value.orEmpty()
        genre = null; found = Load(busy = true); pointed = null; mapMoved = false; toFit = null
        open(Screen.RESULTS)
        searching = viewModelScope.launch {
            val here = LocationSource.fix.value?.at
            // D'abord le voisinage ; à défaut, ce que la recherche simple avait trouvé.
            var list = emptyList<Place>()
            if (here != null) for (km in listOf(8.0, 30.0)) {
                val r = 1000 * km
                list = Repository.attempt { Repository.searchArea(text, offset(offset(here, r, 180.0), r, 270.0), offset(offset(here, r, 0.0), r, 90.0)) }.getOrDefault(emptyList())
                if (list.size >= 3) break
            }
            if (list.isEmpty()) list = known
            if (here != null) list = list.sortedBy { distance(it.at, here) }
            found = Load(list); toFit = list
        }
    }

    /** Le genre cherché ; null : une recherche par nom. */
    var genre by mutableStateOf<Genre?>(null)
        private set
    /** Les résultats suivent-ils la route ? */
    var alongRoute by mutableStateOf(false)
        private set

    /** Tous les lieux d'un genre : le long du trajet si l'on cherche une étape, sinon autour de vous. */
    fun explore(g: Genre) {
        searching?.cancel()
        genre = g; found = Load(busy = true); pointed = null; mapMoved = false; toFit = null
        val nav = NavSession.state.value
        val route = if (target != Target.STOP) null else nav?.route ?: routes.value?.getOrNull(selected)
        alongRoute = route != null
        open(Screen.RESULTS)
        searching = viewModelScope.launch {
            val here = LocationSource.fix.value?.at
            if (route == null && here == null) { found = Load(error = "Position inconnue. Placez la carte où vous voulez, puis « Rechercher dans cette zone »."); mapMoved = true; return@launch }
            Repository.attempt { if (route != null) Repository.alongRoute(g, route.path, nav?.guidance?.along ?: 0.0) else Repository.nearby(g, here!!) }
                .onSuccess { found = Load(it); toFit = it }.onFailure { found = Load(error = Repository.explain(it)); mapMoved = true }
        }
    }
    fun closeResults() = closeSearch()

    fun searchHere(area: Pair<LatLon, LatLon>) {
        searching?.cancel()
        mapMoved = false; pointed = null; alongRoute = false; found = Load(found.value, busy = true)
        val g = genre
        val middle = LatLon((area.first.lat + area.second.lat) / 2, (area.first.lon + area.second.lon) / 2)
        searching = viewModelScope.launch {
            Repository.attempt { if (g != null) Repository.inside(g, area.first, area.second) else Repository.searchArea(query.trim(), area.first, area.second) }
                .onSuccess { l -> found = Load(l.sortedBy { distance(it.at, middle) }) }.onFailure { found = Load(error = Repository.explain(it)); mapMoved = true }
        }
    }

    // --- Préparation du trajet ---
    /** Null : la position actuelle. */
    var from by mutableStateOf<Place?>(null)
        private set
    var to by mutableStateOf<Place?>(null)
        private set
    /** Les étapes, entre le départ et l'arrivée. */
    var stops by mutableStateOf<List<Place>>(emptyList())
        private set
    /** Le panneau des étapes, pendant le guidage. */
    var stages by mutableStateOf(false)
    /** Les autres itinéraires, pendant le guidage ; null : panneau fermé. 0 désigne l'itinéraire suivi. */
    var others by mutableStateOf<Load<List<Route>>?>(null)
        private set
    var other by mutableStateOf(0)
    private var comparing: Job? = null
    fun compare() {
        stages = false; other = 0; others = Load(busy = true)
        comparing?.cancel()
        comparing = viewModelScope.launch {
            Repository.attempt { NavSession.others() }.onSuccess { others = Load(it) }.onFailure { others = Load(error = Repository.explain(it)) }
        }
    }
    fun closeOthers() { comparing?.cancel(); others = null; other = 0 }
    fun takeOther() { others?.value?.getOrNull(other - 1)?.let(NavSession::take); closeOthers() }

    var mode by mutableStateOf(TravelMode.CAR)
        private set
    var routes by mutableStateOf(Load<List<Route>>())
        private set
    var selected by mutableStateOf(0)
    var journeys by mutableStateOf(Load<List<Journey>>())
        private set
    /** La durée de chaque mode, pour les comparer d'un coup d'œil. */
    val durations = mutableStateMapOf<TravelMode, Double>()
    var time by mutableStateOf<Instant?>(null)
        private set
    var arriveBy by mutableStateOf(false)
        private set
    var withBike by mutableStateOf(false)
        private set
    private var planning: Job? = null
    private val cache = HashMap<TravelMode, List<Route>>()
    private var plannedFrom: LatLon? = null

    /** Le GPS s'est ravisé depuis le calcul (premier signal lointain ou périmé) : on recommence. */
    fun moved(at: LatLon) { if (screen == Screen.PLAN && from == null && plannedFrom?.let { distance(it, at) > 1000 } == true) refresh() }

    fun go(p: Place) {
        if (to == null) mode = Settings.now.mode
        to = p
        Settings.remember(p)
        if (screen != Screen.PLAN) open(Screen.PLAN)
        refresh()
    }

    fun pick(at: LatLon) { viewModelScope.launch { go(Repository.reverse(at)) } }

    fun pickMode(m: TravelMode) { mode = m; selected = 0; plan() }
    fun options(change: (RouteOptions) -> RouteOptions) { Settings.update { it.copy(options = change(it.options)) }; cache.remove(TravelMode.CAR); durations.remove(TravelMode.CAR); plan() }
    fun schedule(at: Instant?, arrive: Boolean) {
        time = at; arriveBy = arrive; journeys = Load(); durations.remove(TravelMode.TRANSIT)
        // La voiture se recompte sur place, sans redemander l'itinéraire.
        cache[TravelMode.CAR]?.let { old ->
            val kept = old.getOrNull(selected)?.path
            val list = timed(TravelMode.CAR, old)
            cache[TravelMode.CAR] = list; durations[TravelMode.CAR] = list.first().duration
            if (mode == TravelMode.CAR) { selected = list.indexOfFirst { it.path === kept }.coerceAtLeast(0); routes = Load(list) }
        }
        plan()
    }

    /** Les durées en voiture, à l'heure choisie, la plus courte d'abord. */
    private fun timed(m: TravelMode, list: List<Route>): List<Route> = if (m != TravelMode.CAR) list else list.map { r ->
        val t = time
        if (t == null) Traffic.at(r, Instant.now()) else if (arriveBy) Traffic.Plan(r).until(t) else Traffic.at(r, t)
    }.sortedBy { it.duration }
    fun bike(on: Boolean) { withBike = on; journeys = Load(); plan() }
    fun swap() = arrange(points().reversed())

    /** Tout le trajet dans l'ordre ; null : la position actuelle. */
    fun points(): List<Place?> = listOf(from) + stops + to
    fun movePoint(a: Int, b: Int) = arrange(Stops.move(points(), a, b))
    fun removePoint(i: Int) { if (points().size > 2) arrange(points().filterIndexed { k, _ -> k != i }) }
    fun clearStops() { stops = emptyList() }

    /** Glisse une étape là où elle rallonge le moins le trajet ; à vous de la déplacer ensuite. */
    fun addStop(p: Place) {
        val end = to ?: return go(p)
        if (stops.size >= Stops.MAX) return
        val here = from?.at ?: LocationSource.fix.value?.at
        val i = if (here == null) stops.size + 1 else Stops.bestIndex(listOf(here) + stops.map { it.at } + end.at, p.at)
        arrange(points().toMutableList().apply { add(i, p) })
        Settings.remember(p)
    }

    private fun arrange(list: List<Place?>) {
        // « Ma position » ne suit le GPS qu'au départ ; ailleurs, elle se fige.
        val here = LocationSource.fix.value?.let { Place(HERE, "", it.at) }
        val fixed = list.mapIndexed { i, p -> if (i > 0) p ?: here ?: return else p?.takeIf { it.name != HERE } }
        from = fixed.first(); to = fixed.last(); stops = fixed.subList(1, fixed.size - 1).filterNotNull()
        refresh()
    }
    private val HERE = "Ma position"

    fun refresh() { plannedFrom = null; cache.clear(); durations.clear(); journeys = Load(); routes = Load(); plan() }

    private fun clearPlan() { planning?.cancel(); routes = Load(); journeys = Load(); cache.clear(); durations.clear(); from = null; to = null; stops = emptyList(); time = null; journey = null; original = null }

    private fun plan() {
        val end = to?.at ?: return
        val via = stops
        planning?.cancel()
        planning = viewModelScope.launch {
            routes = Load(cache[mode], busy = true)
            // Le GPS peut mettre quelques secondes à se réveiller.
            var start = from?.at ?: LocationSource.fix.value?.at
            var tries = 0
            while (start == null && tries++ < 20) { delay(500); start = LocationSource.fix.value?.at }
            if (start == null) { val e = "Position inconnue. Activez le GPS ou choisissez un départ."; routes = Load(error = e); journeys = Load(error = e); return@launch }
            plannedFrom = start
            if (mode == TravelMode.TRANSIT && via.isNotEmpty()) { journeys = Load(error = "Les transports ne prennent pas d'étapes. Retirez-les, ou choisissez un autre mode."); routes = Load() }
            else if (mode == TravelMode.TRANSIT) loadJourneys(start, end) else loadRoutes(start, end, mode, via)
            val crow = Stops.crow(listOf(start) + via.map { it.at } + end)
            for (m in listOf(TravelMode.CAR, TravelMode.TRANSIT, TravelMode.BIKE, TravelMode.WALK)) {
                if (m == mode || m in durations) continue
                if (m == TravelMode.TRANSIT) { if (journeys.value == null && via.isEmpty()) loadJourneys(start, end) }
                // Personne ne marche 80 km ; inutile de solliciter le serveur.
                else if (crow < (when (m) { TravelMode.WALK -> 40_000; TravelMode.BIKE -> 150_000; else -> 3_000_000 })) {
                    Repository.attempt { Repository.routes(start, end, m, Settings.now.options, alternates = if (m == TravelMode.CAR) 2 else 0, via = via) }.onSuccess { val l = timed(m, it); cache[m] = l; durations[m] = l.first().duration }
                }
            }
        }
    }

    private suspend fun loadRoutes(a: LatLon, b: LatLon, m: TravelMode, via: List<Place>) {
        cache[m]?.let { selected = selected.coerceIn(0, it.lastIndex); routes = Load(it); durations[m] = it.first().duration; return }
        selected = 0
        routes = Load(busy = true)
        Repository.attempt { Repository.routes(a, b, m, Settings.now.options, alternates = 2, via = via) }
            .onSuccess { val l = timed(m, it); cache[m] = l; durations[m] = l.first().duration; routes = Load(l) }.onFailure { routes = Load(error = Repository.explain(it)) }
    }

    private suspend fun loadJourneys(a: LatLon, b: LatLon) {
        if (journeys.value != null && !journeys.busy) return
        journeys = Load(journeys.value, busy = true)
        Repository.attempt { Repository.journeys(a, b, time ?: Instant.now(), arriveBy, withBike) }
            .onSuccess { found -> val list = applySwaps(found); journeys = Load(list); list.firstOrNull { !it.blocked }?.let { durations[TravelMode.TRANSIT] = it.duration.seconds.toDouble() } }
            .onFailure { journeys = Load(error = Repository.explain(it)) }
    }

    /** Les trajets s'affichent d'abord tels quels, puis se remplacent un à un. */
    private suspend fun applySwaps(found: List<Journey>): List<Journey> {
        val rules = Settings.now.swaps
        if (!rules.active || found.isEmpty()) return found
        val list = found.toMutableList()
        journeys = Load(found, busy = true)
        for (i in list.indices) { list[i] = Repository.autoReplace(list[i], rules); journeys = Load(list.toList(), busy = true) }
        // Deux bus voisins remplacés par le même vélo donnent le même trajet.
        return list.distinctBy { j -> j.legs.map { Triple(it.kind, it.line, if (it.kind.street) null else it.start) } }
            .sortedWith(compareBy<Journey> { it.blocked }.thenBy { it.end }.thenBy { it.duration })
    }

    fun start() {
        val r = routes.value?.getOrNull(selected) ?: return
        val d = to ?: return
        NavSession.start(r, d, stops)
    }

    // --- Trajet en transports ---
    var journey by mutableStateOf<Journey?>(null)
        private set
    private var original: Journey? = null
    val edited: Boolean get() = journey != null && journey !== original
    var editing by mutableStateOf(false)
        private set
    var editError by mutableStateOf<String?>(null)

    fun openJourney(j: Journey) { journey = j; original = j.before ?: j; editError = null; open(Screen.JOURNEY) }
    fun restore() { journey = original; editError = null }

    fun replace(index: Int, by: LegKind) {
        val j = journey ?: return
        if (editing) return
        editing = true; editError = null
        viewModelScope.launch {
            Repository.attempt { Repository.replaceLeg(j, index, by) }.onSuccess { journey = it }.onFailure { editError = Repository.explain(it) }
            editing = false
        }
    }

    /** Lance le guidage à pied ou à vélo sur une seule étape du trajet. */
    fun guide(leg: Leg) {
        val a = leg.from.at ?: return
        val b = leg.to.at ?: return
        editing = true; editError = null
        viewModelScope.launch {
            val here = LocationSource.fix.value?.at?.takeIf { distance(it, a) < 1500 } ?: a
            Repository.attempt { Repository.routes(here, b, if (leg.kind == LegKind.BIKE) TravelMode.BIKE else TravelMode.WALK, Settings.now.options).first() }
                .onSuccess { NavSession.start(it, Place(leg.to.name, "", b)) }.onFailure { editError = Repository.explain(it) }
            editing = false
        }
    }

    // --- Arrêts et horaires ---
    var nearby by mutableStateOf(Load<List<StopPlace>>())
        private set
    var stop by mutableStateOf<StopPlace?>(null)
        private set
    var departures by mutableStateOf(Load<List<Departure>>())
        private set
    var trip by mutableStateOf(Load<Journey>())
        private set
    var stopQuery by mutableStateOf("")
        private set
    private var stopJob: Job? = null

    fun around(center: LatLon?) {
        open(Screen.AROUND); stop = null; stopQuery = ""
        val at = LocationSource.fix.value?.at ?: center ?: return
        stopJob?.cancel()
        stopJob = viewModelScope.launch {
            nearby = Load(busy = true)
            Repository.attempt { Repository.stopsAround(at) }.onSuccess { nearby = Load(it) }.onFailure { nearby = Load(error = Repository.explain(it)) }
        }
    }

    fun typeStop(text: String) {
        stopQuery = text; stop = null
        stopJob?.cancel()
        if (text.trim().length < 2) return
        stopJob = viewModelScope.launch {
            delay(350)
            nearby = Load(busy = true)
            Repository.attempt { Repository.findStops(text.trim(), LocationSource.fix.value?.at) }.onSuccess { nearby = Load(it) }.onFailure { nearby = Load(error = Repository.explain(it)) }
        }
    }

    fun openStop(s: StopPlace?) {
        stop = s; stopJob?.cancel()
        if (s == null) return
        stopJob = viewModelScope.launch {
            departures = Load(busy = true)
            while (true) {
                Repository.attempt { Repository.departures(s.id) }.onSuccess { departures = Load(it) }.onFailure { if (departures.value == null) departures = Load(error = Repository.explain(it)) }
                delay(60_000)
            }
        }
    }

    fun pauseStops() { stopJob?.cancel() }

    fun openTrip(d: Departure) {
        trip = Load(busy = true); open(Screen.TRIP)
        viewModelScope.launch { Repository.attempt { Repository.trip(d.tripId) }.onSuccess { trip = Load(it, if (it == null) "Course introuvable." else null) }.onFailure { trip = Load(error = Repository.explain(it)) } }
    }

    // --- Info trafic ---
    var idfTraffic by mutableStateOf(Load<List<LineReport>>())
        private set
    var sncfTraffic by mutableStateOf(Load<List<LineReport>>())
        private set

    fun loadTraffic() {
        val p = Settings.now
        if (p.hasPrim) viewModelScope.launch { idfTraffic = Load(idfTraffic.value, busy = true); Repository.attempt { Repository.traffic(Navitia.PRIM) }.onSuccess { idfTraffic = Load(it) }.onFailure { idfTraffic = Load(error = Repository.explain(it)) } }
        if (p.hasSncf) viewModelScope.launch { sncfTraffic = Load(sncfTraffic.value, busy = true); Repository.attempt { Repository.traffic(Navitia.SNCF) }.onSuccess { sncfTraffic = Load(it) }.onFailure { sncfTraffic = Load(error = Repository.explain(it)) } }
    }

    // --- Relais ---
    var relayNote by mutableStateOf("")
        private set
    fun testRelay() { relayNote = "Essai…"; viewModelScope.launch { relayNote = Repository.testRelay() } }

    // --- Carburants ---
    var stations by mutableStateOf<List<Station>>(emptyList())
        private set
    var station by mutableStateOf<Station?>(null)
    var fuelNote by mutableStateOf("")
        private set
    /** Les bornes électriques, chargées seulement si on les demande. */
    var chargers by mutableStateOf<List<Station>>(emptyList())
        private set
    var chargeNote by mutableStateOf("")
        private set
    private var chargeJob: kotlinx.coroutines.Job? = null
    fun loadChargers() {
        if (!Settings.now.showFuel || !Settings.now.charge || chargeJob?.isActive == true) return
        chargeJob = viewModelScope.launch { Repository.attempt { Repository.chargers() }.onSuccess { chargers = it; chargeNote = "" }.onFailure { if (chargers.isEmpty()) chargeNote = "Bornes électriques indisponibles." } }
    }

    var tracks by mutableStateOf<List<Track>>(emptyList()); private set
    var railNote by mutableStateOf(""); private set
    /** Le panneau du partage de position. */
    var sharing by mutableStateOf(false)
    /** Le panneau des calques est-il ouvert ? */
    var layers by mutableStateOf(false)
    private var railJob: kotlinx.coroutines.Job? = null
    fun loadRails() {
        if (!Settings.now.showRails || tracks.isNotEmpty() || railJob?.isActive == true) return
        railJob = viewModelScope.launch { Repository.attempt { Repository.rails() }.onSuccess { tracks = it; railNote = "" }.onFailure { railNote = "Tracé des lignes indisponible." } }
    }

    fun loadStations() {
        if (!Settings.now.showFuel) return
        viewModelScope.launch { Repository.attempt { Repository.stations() }.onSuccess { stations = it; fuelNote = "" }.onFailure { fuelNote = "Prix des carburants indisponibles." } }
    }
}
