package fr.ynosnava.nova.car

import android.content.Intent
import android.text.SpannableString
import android.text.Spanned
import androidx.car.app.AppManager
import androidx.car.app.CarContext
import androidx.car.app.CarToast
import androidx.car.app.Screen
import androidx.car.app.model.*
import androidx.car.app.navigation.NavigationManager
import androidx.car.app.navigation.NavigationManagerCallback
import androidx.car.app.navigation.model.*
import androidx.car.app.navigation.model.Step as CarStep
import androidx.car.app.navigation.model.Lane as CarLane
import androidx.core.graphics.drawable.IconCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import fr.ynosnava.nova.core.*
import fr.ynosnava.nova.core.Place
import fr.ynosnava.nova.data.Repository
import fr.ynosnava.nova.data.Settings
import fr.ynosnava.nova.map.Icons
import fr.ynosnava.nova.nav.LocationSource
import fr.ynosnava.nova.nav.NavSession
import fr.ynosnava.nova.nav.NavState
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.Duration
import java.time.ZonedDateTime

private fun metres(m: Double): Distance = when {
    m < 975 -> Distance.create(if (m < 250) (m / 10).toInt() * 10.0 else (m / 50).toInt() * 50.0, Distance.UNIT_METERS)
    m < 9950 -> Distance.create(m / 1000, Distance.UNIT_KILOMETERS_P1)
    else -> Distance.create(m / 1000, Distance.UNIT_KILOMETERS)
}

private fun icon(b: android.graphics.Bitmap) = CarIcon.Builder(IconCompat.createWithBitmap(b)).build()

private const val ZOOM_STEP = 0.6

/** L'écran de conduite : la carte, et le guidage quand un trajet est lancé. */
class DriveScreen(context: CarContext, private val renderer: CarRenderer) : Screen(context) {
    private val navigation = context.getCarService(NavigationManager::class.java)
    private var announced = false
    private var key: Any? = null

    init {
        lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onCreate(owner: LifecycleOwner) {
                navigation.setNavigationManagerCallback(object : NavigationManagerCallback {
                    override fun onStopNavigation() = NavSession.stop()
                })
                renderer.onFollowChange = { invalidate() }
                lifecycleScope.launch { NavSession.state.collect(::onNav) }
            }
            override fun onResume(owner: LifecycleOwner) = renderer.endPreview()
            override fun onDestroy(owner: LifecycleOwner) { if (announced) runCatching { navigation.navigationEnded() }; runCatching { navigation.clearNavigationManagerCallback() } }
        })
    }

    /** « Aller à… » demandé par la voix ou une autre appli. */
    fun open(intent: Intent) {
        if (intent.action != CarContext.ACTION_NAVIGATE) return
        val body = intent.data?.schemeSpecificPart ?: return
        val c = body.substringBefore('?').split(',').mapNotNull { it.toDoubleOrNull() }
        if (c.size == 2 && c[0] != 0.0) lifecycleScope.launch { screenManager.push(PreviewScreen(carContext, renderer, Repository.reverse(LatLon(c[0], c[1])))) }
        else body.substringAfter("q=", "").replace('+', ' ').takeIf { it.isNotBlank() }?.let { screenManager.push(FindScreen(carContext, renderer, it)) }
    }

    private fun onNav(s: NavState?) {
        if (s != null && !announced) { announced = true; runCatching { navigation.navigationStarted() } }
        if (s == null && announced) { announced = false; runCatching { navigation.navigationEnded() } }
        val g = s?.guidance
        if (s != null && g?.next != null) runCatching { navigation.updateTrip(trip(s, g)) }
        // On ne redessine que si le conducteur verrait une différence.
        val now = listOf(s?.route, s?.rerouting, s?.problem, g?.next, g?.nextDistance?.let(::formatDistance), g?.lanes, g?.arrived, g?.remainingTime?.let { (it / 60).toInt() })
        if (now != key) { key = now; invalidate() }
    }

    private fun trip(s: NavState, g: Guidance): Trip = Trip.Builder()
        .addStep(step(g.next!!, g.lanes), estimate(g.nextDistance, (g.remainingTime - s.route.steps.dropWhile { it !== g.next }.sumOf { it.duration }).coerceAtLeast(0.0)))
        .addDestination(Destination.Builder().setName(s.destination.name).build(), estimate(g.remainingDistance, g.remainingTime))
        .setCurrentRoad(g.road.ifBlank { " " }).build()

    private fun estimate(m: Double, seconds: Double) = TravelEstimate.Builder(metres(m), ZonedDateTime.now().plusSeconds(seconds.toLong()))
        .setRemainingTimeSeconds(seconds.toLong()).setRemainingTimeColor(CarColor.GREEN).build()

    private fun maneuver(st: Step): Maneuver {
        val type = when (st.turn) {
            Turn.DEPART -> Maneuver.TYPE_DEPART; Turn.STRAIGHT -> Maneuver.TYPE_STRAIGHT; Turn.SLIGHT_LEFT -> Maneuver.TYPE_TURN_SLIGHT_LEFT; Turn.LEFT -> Maneuver.TYPE_TURN_NORMAL_LEFT
            Turn.SHARP_LEFT -> Maneuver.TYPE_TURN_SHARP_LEFT; Turn.UTURN -> Maneuver.TYPE_U_TURN_LEFT; Turn.SLIGHT_RIGHT -> Maneuver.TYPE_TURN_SLIGHT_RIGHT; Turn.RIGHT -> Maneuver.TYPE_TURN_NORMAL_RIGHT
            Turn.SHARP_RIGHT -> Maneuver.TYPE_TURN_SHARP_RIGHT; Turn.FORK_LEFT -> Maneuver.TYPE_FORK_LEFT; Turn.FORK_RIGHT -> Maneuver.TYPE_FORK_RIGHT; Turn.EXIT_LEFT -> Maneuver.TYPE_OFF_RAMP_NORMAL_LEFT
            Turn.EXIT_RIGHT -> Maneuver.TYPE_OFF_RAMP_NORMAL_RIGHT; Turn.MERGE -> Maneuver.TYPE_MERGE_SIDE_UNSPECIFIED
            Turn.ROUNDABOUT -> if (st.roundaboutExit != null) Maneuver.TYPE_ROUNDABOUT_ENTER_AND_EXIT_CCW else Maneuver.TYPE_ROUNDABOUT_ENTER_CCW
            Turn.FERRY -> Maneuver.TYPE_FERRY_BOAT; Turn.ARRIVE -> Maneuver.TYPE_DESTINATION
        }
        return Maneuver.Builder(type).setIcon(icon(Icons.turn(st.turn, st.roundaboutExit, 192, card.ink, st.ring))).apply {
            if (type == Maneuver.TYPE_ROUNDABOUT_ENTER_AND_EXIT_CCW) setRoundaboutExitNumber(st.roundaboutExit!!.coerceAtLeast(1))
        }.build()
    }

    private fun step(st: Step, lanes: LaneGroup?): CarStep = CarStep.Builder(st.headline).setManeuver(maneuver(st)).apply {
        if (st.road.isNotBlank()) setRoad(st.road)
        if (lanes != null && lanes.lanes.size <= 8) {
            for (l in lanes.lanes) addLane(CarLane.Builder().apply { for (a in l.arrows.ifEmpty { listOf(LaneArrow.STRAIGHT) }) addDirection(LaneDirection.create(shape(a), l.good && (l.use == null || a == l.use))) }.build())
            setLanesImage(icon(Icons.lanes(lanes.lanes, 96, card.signal, card.dim)))
        }
    }.build()

    /**
     * La consigne en cours, à l'écran. Avec des voies, elle tient sur une ligne et les flèches partent
     * dans l'image du carrefour : l'hôte retire les voies quand la carte est trop haute, jamais cette image.
     */
    private fun shown(g: Guidance): RoutingInfo {
        val st = g.next!!; val lanes = g.lanes?.lanes
        val b = RoutingInfo.Builder()
        if (lanes == null) b.setCurrentStep(step(st, null), metres(g.nextDistance))
        else b.setCurrentStep(CarStep.Builder(st.brief(24)).setManeuver(maneuver(st)).build(), metres(g.nextDistance)).setJunctionImage(icon(Icons.lanesCard(lanes, card.ink)))
        g.afterNext?.let { b.setNextStep(step(it, null)) }
        return b.build()
    }

    private fun shape(a: LaneArrow): Int = when (a) {
        LaneArrow.LEFT -> LaneDirection.SHAPE_NORMAL_LEFT; LaneArrow.SLIGHT_LEFT -> LaneDirection.SHAPE_SLIGHT_LEFT; LaneArrow.SHARP_LEFT -> LaneDirection.SHAPE_SHARP_LEFT
        LaneArrow.STRAIGHT -> LaneDirection.SHAPE_STRAIGHT; LaneArrow.SLIGHT_RIGHT -> LaneDirection.SHAPE_SLIGHT_RIGHT; LaneArrow.RIGHT -> LaneDirection.SHAPE_NORMAL_RIGHT
        LaneArrow.SHARP_RIGHT -> LaneDirection.SHAPE_SHARP_RIGHT; LaneArrow.UTURN -> LaneDirection.SHAPE_U_TURN_LEFT
    }

    /** L'hôte écrit en clair : sa carte de guidage garde la version sombre du thème. */
    private val card get() = fr.ynosnava.nova.data.Settings.now.skin(true).takeIf { !it.light } ?: Skin.of(Look.NOVA, true)

    private fun zoom(plus: Boolean): Action = Action.Builder().setIcon(icon(Icons.zoom(96, plus)))
        .setOnClickListener { renderer.zoom(if (plus) ZOOM_STEP else -ZOOM_STEP) }.build()

    override fun onGetTemplate(): Template {
        val s = NavSession.state.value
        val g = s?.guidance
        val strip = ActionStrip.Builder()
        if (s == null) {
            strip.addAction(Action.Builder().setTitle("Rechercher").setOnClickListener { screenManager.push(FindScreen(carContext, renderer)) }.build())
            strip.addAction(Action.Builder().setTitle("Lieux").setOnClickListener { screenManager.push(PlacesScreen(carContext, renderer)) }.build())
        } else strip.addAction(Action.Builder().setTitle(if (g?.arrived == true) "Terminer" else "Arrêter").setOnClickListener { NavSession.stop() }.build())
        if (s != null && g?.arrived != true) strip.addAction(Action.Builder().setTitle("Itinéraires").setOnClickListener { screenManager.push(OthersScreen(carContext, renderer)) }.build())
        if (!renderer.following) strip.addAction(Action.Builder().setTitle("Recentrer").setOnClickListener { renderer.recenter(); invalidate() }.build())
        val t = NavigationTemplate.Builder().setActionStrip(strip.build()).setBackgroundColor(CarColor.createCustom(card.panel, card.panel))
        // Une action de carte n'a droit qu'à une icône ; l'hôte les range lui-même au bord.
        if (carContext.carAppApiLevel >= 2) t.setMapActionStrip(ActionStrip.Builder().addAction(zoom(true)).addAction(zoom(false)).build())
        if (s == null) return t.build()
        t.setNavigationInfo(when {
            s.problem != null && s.guidance?.offRoute == true -> MessageInfo.Builder("Hors de l'itinéraire").setText(s.problem).build()
            g?.arrived == true -> MessageInfo.Builder("Vous êtes arrivé").setText(s.destination.name).build()
            g?.next == null || s.rerouting -> RoutingInfo.Builder().setLoading(true).build()
            else -> shown(g)
        })
        if (g != null && !g.arrived) t.setDestinationTravelEstimate(estimate(g.remainingDistance, g.remainingTime))
        return t.build()
    }
}

private fun row(p: Place, onClick: () -> Unit): Row = Row.Builder().setTitle(p.name).apply {
    val here = LocationSource.fix.value?.at
    val away = here?.let { formatDistance(distance(it, p.at)) }
    listOfNotNull(away, p.note.substringAfterLast(" · ").ifBlank { null }, p.detail.ifBlank { null }).joinToString(" · ").takeIf { it.isNotBlank() }?.let { addText(it) }
}.setOnClickListener(onClick).build()

class FindScreen(context: CarContext, private val renderer: CarRenderer, private val initial: String = "") : Screen(context) {
    private var results: List<Place> = Settings.now.recents.take(6)
    private var busy = false
    private var job: Job? = null

    init { if (initial.isNotBlank()) find(initial, 0) }

    private fun find(text: String, wait: Long) {
        job?.cancel()
        if (text.trim().length < 2) { results = Settings.now.recents.take(6); busy = false; invalidate(); return }
        job = lifecycleScope.launch {
            delay(wait)
            busy = true; invalidate()
            val at = LocationSource.fix.value?.at; val genre = Genre.of(text, whole = true)
            Repository.attempt { if (genre != null && at != null) Repository.nearby(genre, at) else Repository.search(text.trim(), at) }.onSuccess { results = it.take(6) }
                .onFailure { results = emptyList(); CarToast.makeText(carContext, Repository.explain(it), CarToast.LENGTH_LONG).show() }
            busy = false; invalidate()
        }
    }

    override fun onGetTemplate(): Template = SearchTemplate.Builder(object : SearchTemplate.SearchCallback {
        override fun onSearchTextChanged(searchText: String) = find(searchText, 500)
        override fun onSearchSubmitted(searchText: String) = find(searchText, 0)
    }).setHeaderAction(Action.BACK).setSearchHint("Adresse, lieu, gare…").setInitialSearchText(initial).setShowKeyboardByDefault(initial.isBlank()).apply {
        if (busy) setLoading(true) else setItemList(ItemList.Builder().setNoItemsMessage("Aucun lieu trouvé").apply { results.forEach { p -> addItem(row(p) { screenManager.push(PreviewScreen(carContext, renderer, p.copy(note = ""))) }) } }.build())
    }.build()
}

class PlacesScreen(context: CarContext, private val renderer: CarRenderer) : Screen(context) {
    override fun onGetTemplate(): Template {
        val p = Settings.now
        // Vos lieux d'abord, puis les destinations récentes, autant que la voiture en accepte.
        val most = if (carContext.carAppApiLevel >= 2) runCatching { carContext.getCarService(androidx.car.app.constraints.ConstraintManager::class.java).getContentLimit(androidx.car.app.constraints.ConstraintManager.CONTENT_LIMIT_TYPE_LIST) }.getOrDefault(6) else 6
        val list = (p.places + p.recents.filter { it !in p.places }).take(most)
        return ListTemplate.Builder().setTitle("Lieux").setHeaderAction(Action.BACK)
            .setSingleList(ItemList.Builder().setNoItemsMessage("Aucun lieu enregistré").apply { list.forEach { x -> addItem(row(x) { screenManager.push(PreviewScreen(carContext, renderer, x)) }) } }.build()).build()
    }
}

private fun title(r: Route): CharSequence = SpannableString("  · " + (r.via.ifBlank { "Itinéraire" })).apply {
    setSpan(DurationSpan.create(Duration.ofSeconds(r.duration.toLong())), 0, 1, Spanned.SPAN_INCLUSIVE_INCLUSIVE)
}

private fun detail(r: Route, more: String = ""): CharSequence = SpannableString("  · " + (if (r.tolls.isNotEmpty() || r.hasTollRoad) "Péage" else "Sans péage") + more).apply {
    setSpan(DistanceSpan.create(metres(r.length)), 0, 1, Spanned.SPAN_INCLUSIVE_INCLUSIVE)
}

/**
 * Le même choix, sans compte à rebours. L'hôte lance de lui-même le trajet au bout de quelques secondes ;
 * dès que le conducteur touche la carte ou la liste, il regarde : on attend alors qu'il décide.
 */
private fun calmChoice(name: String, list: List<Route>, selected: Int, note: (Route) -> String, go: String, extra: Action?, onSelect: (Int) -> Unit, onGo: () -> Unit): Template =
    MapWithContentTemplate.Builder().setContentTemplate(ListTemplate.Builder().setHeader(Header.Builder().setTitle(name).setStartHeaderAction(Action.BACK).build())
        .setSingleList(ItemList.Builder().apply { list.forEach { r ->
            addItem(Row.Builder().setTitle(formatDuration(r.duration) + " · " + r.via.ifBlank { "Itinéraire" }).addText(formatDistance(r.length) + " · " + (if (r.tolls.isNotEmpty() || r.hasTollRoad) "Péage" else "Sans péage") + note(r)).build())
        } }.setSelectedIndex(selected).setOnSelectedListener(onSelect).build()).build())
        .setActionStrip(ActionStrip.Builder().addAction(Action.Builder().setTitle(go).setFlags(Action.FLAG_PRIMARY).setBackgroundColor(CarColor.PRIMARY).setOnClickListener(onGo).build()).apply { extra?.let(::addAction) }.build()).build()

/** Les itinéraires, leur durée et leurs péages, avant de démarrer. */
class PreviewScreen(context: CarContext, private val renderer: CarRenderer, private val to: Place) : Screen(context) {
    private var routes: List<Route>? = null
    private var error: String? = null
    private var selected = 0
    private var noToll = Settings.now.options.avoidTolls
    private var job: Job? = null

    /** Le conducteur regarde de lui-même : plus rien ne part tout seul. */
    private var calm = false

    init {
        load()
        renderer.onTouch = ::look
        lifecycle.addObserver(object : DefaultLifecycleObserver { override fun onDestroy(owner: LifecycleOwner) { renderer.onTouch = {}; renderer.endPreview() } })
    }

    private fun look() { if (!calm && carContext.carAppApiLevel >= 7) { calm = true; if (routes != null) invalidate() } }

    private fun load() {
        routes = null; error = null; selected = 0
        job?.cancel()
        job = lifecycleScope.launch {
            var from = LocationSource.fix.value
            var tries = 0
            while (from == null && tries++ < 20) { delay(500); from = LocationSource.fix.value }
            if (from == null) error = "Position inconnue. Ouvrez Nova-Maps sur le téléphone et autorisez la position."
            else Repository.attempt { Repository.routes(from.at, to.at, TravelMode.CAR, Settings.now.options.copy(avoidTolls = noToll), from.bearing, 2) }
                .onSuccess { routes = it.take(3); renderer.showPreview(it.take(3), 0) }.onFailure { error = Repository.explain(it) }
            invalidate()
        }
    }

    override fun onGetTemplate(): Template {
        error?.let { return MessageTemplate.Builder(it).setTitle(to.name).setHeaderAction(Action.BACK).addAction(Action.Builder().setTitle("Réessayer").setOnClickListener { load(); invalidate() }.build()).build() }
        @Suppress("DEPRECATION")
        val t = RoutePreviewNavigationTemplate.Builder().setTitle(to.name).setHeaderAction(Action.BACK)
            .setActionStrip(ActionStrip.Builder().addAction(toll()).build())
        val list = routes ?: return t.setLoading(true).build()
        if (calm) return calmChoice(to.name, list, selected, { " · " + Traffic.formatMargin(it.margin) }, "Démarrer", toll(), { selected = it; renderer.showPreview(list, it); invalidate() }, ::go)
        return t.setItemList(ItemList.Builder().apply { list.forEach { r -> addItem(Row.Builder().setTitle(title(r)).addText(detail(r, " · " + Traffic.formatMargin(r.margin))).build()) } }
            .setSelectedIndex(selected).setOnSelectedListener { selected = it; renderer.showPreview(list, it); look() }.setOnItemsVisibilityChangedListener { _, _ -> }.build())
            .setNavigateAction(Action.Builder().setTitle("Démarrer").setOnClickListener(::go).build()).build()
    }

    private fun toll(): Action = Action.Builder().setTitle(if (noToll) "Avec péage" else "Sans péage").setOnClickListener { noToll = !noToll; load(); invalidate() }.build()
    private fun go() { routes?.getOrNull(selected)?.let { NavSession.start(it, to); screenManager.popToRoot() } }
}

/** Pendant un trajet : les autres façons d'arriver, comparées à l'itinéraire suivi. */
class OthersScreen(context: CarContext, private val renderer: CarRenderer) : Screen(context) {
    private var routes: List<Route>? = null
    private var note: String? = null
    private var selected = 0

    private var calm = false
    private fun look() { if (!calm && carContext.carAppApiLevel >= 7) { calm = true; if (routes != null) invalidate() } }

    init {
        renderer.onTouch = ::look
        lifecycle.addObserver(object : DefaultLifecycleObserver { override fun onDestroy(owner: LifecycleOwner) { renderer.onTouch = {}; renderer.endPreview() } })
        lifecycleScope.launch {
            Repository.attempt { NavSession.others() }
                .onSuccess { if (it.isEmpty()) note = "Aucun autre itinéraire d'ici." else { routes = it; renderer.showPreview(it, 0) } }.onFailure { note = Repository.explain(it) }
            invalidate()
        }
    }

    override fun onGetTemplate(): Template {
        val s = NavSession.state.value
        val title = "Itinéraires"
        if (s == null) note = "Le trajet est terminé."
        note?.let { return MessageTemplate.Builder(it).setTitle(title).setHeaderAction(Action.BACK).addAction(Action.Builder().setTitle("Retour").setOnClickListener { screenManager.pop() }.build()).build() }
        val t = RoutePreviewNavigationTemplate.Builder().setTitle(title).setHeaderAction(Action.BACK)
        val list = routes ?: return t.setLoading(true).build()
        val left = s?.guidance?.remainingTime ?: s?.route?.duration ?: 0.0
        fun gap(r: Route) = Math.round((r.duration - left) / 60).let { if (it == 0L) " · pareil" else if (it > 0) " · +$it min" else " · −${-it} min" }
        fun take() { list.getOrNull(selected)?.let(NavSession::take); screenManager.popToRoot() }
        if (calm) return calmChoice(title, list, selected, ::gap, "Prendre", null, { selected = it; renderer.showPreview(list, it); invalidate() }, ::take)
        return t.setItemList(ItemList.Builder().apply { list.forEach { r -> addItem(Row.Builder().setTitle(title(r)).addText(detail(r, gap(r))).build()) } }
            .setSelectedIndex(selected).setOnSelectedListener { selected = it; renderer.showPreview(list, it); look() }.setOnItemsVisibilityChangedListener { _, _ -> }.build())
            .setNavigateAction(Action.Builder().setTitle("Prendre celui-ci").setOnClickListener(::take).build()).build()
    }
}
