package fr.ynosnava.nova.ui

import android.app.Activity
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import fr.ynosnava.nova.core.*
import fr.ynosnava.nova.data.Settings
import fr.ynosnava.nova.map.Marker
import fr.ynosnava.nova.map.NovaMap
import fr.ynosnava.nova.nav.LocationSource
import fr.ynosnava.nova.nav.NavSession
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

@Composable
fun NovaRoot(vm: NovaViewModel) {
    val prefs by Settings.prefs.collectAsStateWithLifecycle()
    val fix by LocationSource.fix.collectAsStateWithLifecycle()
    val nav by NavSession.state.collectAsStateWithLifecycle()
    val free by NavSession.freeDrive.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val density = LocalDensity.current
    val map = remember { NovaMap(context, carScreen = false) }
    var following by remember { mutableStateOf(true) }
    var center by remember { mutableStateOf<LatLon?>(null) }
    var zoom by remember { mutableDoubleStateOf(10.0) }
    val bearing = remember { mutableDoubleStateOf(0.0) }
    var headingUp by remember { mutableStateOf(false) }
    DisposableEffect(map) {
        map.onBearing = { bearing.doubleValue = it }
        map.onOrient = { headingUp = it }
        map.onFollowChange = { following = it }
        map.onLongPress = { if (NavSession.state.value == null) vm.pick(it) }
        map.onGesture = { if (vm.screen == Screen.RESULTS) vm.mapMoved = true }
        map.onMarker = { id ->
            if (id.startsWith("station:")) id.removePrefix("station:").let { k -> vm.station = (if (k.startsWith("e")) vm.chargers else vm.stations).firstOrNull { it.id == k } }
            else if (id.startsWith("place:")) vm.pointed = id.removePrefix("place:").toInt()
        }
        map.onAlternate = { if (vm.others != null) vm.other = it else vm.selected = it }
        map.onIdle = { at, z -> center = at; zoom = z }
        onDispose { map.destroy() }
    }
    // Le capteur ne tourne que carte orientée, hors trajet, appli à l'écran.
    androidx.lifecycle.compose.LifecycleStartEffect(headingUp && nav == null) {
        val h = if (headingUp && nav == null) fr.ynosnava.nova.nav.Heading(context) { map.setHeading(it) }.also { it.start() } else null
        onStopOrDispose { h?.stop() }
    }
    LaunchedEffect(prefs.arrowColor, prefs.arrowImage, prefs.arrowTurns) { map.setCursor(fr.ynosnava.nova.map.Cursor(prefs)) }
    LaunchedEffect(Nova.skin, prefs.satellite) { map.setLook(Nova.skin, prefs.satellite) }
    LaunchedEffect(prefs.showRails) { while (prefs.showRails && vm.tracks.isEmpty()) { vm.loadRails(); kotlinx.coroutines.delay(60_000) } }
    // Au volant, les lignes de métro ne feraient que gêner.
    val rails = vm.tracks.takeIf { prefs.showRails && nav == null && it.isNotEmpty() }
    LaunchedEffect(rails) { map.setRails(rails?.let { withContext(Dispatchers.Default) { NovaMap.RailData(it) } }) }

    val s = nav
    val guidance = s?.guidance
    // La flèche en trajet, collée à la route ; le point sinon.
    LaunchedEffect(fix, guidance, s == null) {
        val f = fix ?: return@LaunchedEffect
        if (s == null) vm.moved(f.at)
        if (guidance != null) { map.moveTo(guidance.position, guidance.bearing, f.speed, true); if (vm.other == 0) map.setDriven(guidance.along) } else map.moveTo(f.at, f.bearing, f.speed, s != null)
    }
    LaunchedEffect(s?.route) { if (s != null) { vm.closeOthers(); map.follow(true) } }
    LaunchedEffect(s == null) { if (s == null) vm.closeOthers() }
    // Comparer : tout le trajet restant à l'écran, chaque itinéraire touchable.
    val choices = if (s != null && vm.others != null) listOf(s.route) + vm.others?.value.orEmpty() else null
    LaunchedEffect(vm.others) {
        if (s == null) return@LaunchedEffect
        if (choices == null) { map.follow(true); return@LaunchedEffect }
        fun px(v: Int) = with(density) { v.dp.roundToPx() }
        map.fit(s.route.path.slice(guidance?.along ?: 0.0, s.route.length) + choices.drop(1).flatMap { it.path.points }, px(40), px(190), px(40), px(200 + 72 * choices.size))
    }

    val planning = vm.screen == Screen.PLAN || vm.screen == Screen.JOURNEY
    val routes = vm.routes.value.orEmpty()
    LaunchedEffect(s?.route, s?.hazards, routes, vm.selected, vm.mode, vm.screen, vm.others, vm.other) {
        when {
            choices != null -> map.setRoutes(choices, vm.other.coerceAtMost(choices.lastIndex))
            s != null -> map.setRoutes(listOf(s.route), 0, s.hazards)
            planning && vm.mode != TravelMode.TRANSIT -> map.setRoutes(routes, vm.selected)
            else -> map.setRoutes(emptyList(), 0)
        }
    }
    val shown = if (s != null || !planning || vm.mode != TravelMode.TRANSIT) null else vm.journey ?: vm.journeys.value?.firstOrNull()
    LaunchedEffect(shown) { map.setJourney(shown) }
    // Cadrer le trajet dès qu'il est connu, au-dessus du panneau.
    LaunchedEffect(routes.getOrNull(vm.selected), shown, s == null) {
        if (s != null) return@LaunchedEffect
        val points = shown?.legs?.flatMap { it.shape } ?: routes.getOrNull(vm.selected)?.path?.points.takeIf { planning } ?: return@LaunchedEffect
        fun px(v: Int) = with(density) { v.dp.roundToPx() }
        map.fit(points, px(40), px(if (vm.screen == Screen.JOURNEY) 130 else 180 + 46 * vm.stops.size.coerceAtMost(2)), px(40), if (vm.screen == Screen.JOURNEY) map.view.height / 2 + px(30) else (map.view.height * if (vm.stops.isEmpty()) .5f else .45f).toInt() + px(20))
    }
    LaunchedEffect(prefs.showFuel) { while (true) { vm.loadStations(); kotlinx.coroutines.delay(600_000) } }
    LaunchedEffect(prefs.showFuel, prefs.charge) { while (prefs.showFuel && prefs.charge) { vm.loadChargers(); kotlinx.coroutines.delay(if (vm.chargers.isEmpty()) 60_000 else 3_600_000) } }
    val fuelOn = prefs.showFuel && vm.others == null && zoom >= 6 && if (s != null) s.route.mode == TravelMode.CAR else vm.screen == Screen.MAP
    LaunchedEffect(vm.stations, vm.chargers, prefs.charge, prefs.chargeMin, prefs.chargeRange, prefs.fuels, prefs.ranges, fuelOn, center, zoom) {
        val a = if (fuelOn) map.area() else null
        map.setFuel(if (a == null) emptyList() else withContext(Dispatchers.Default) {
            Fuels.pins(vm.stations, prefs.fuels, a.first, a.second) + if (prefs.charge) Chargers.pins(vm.chargers, prefs.chargeMin, a.first, a.second, zoom) else emptyList()
        }, prefs.ranges, prefs.chargeRange)
    }
    // Chercher une étape sans quitter le guidage.
    val adding = s != null && vm.target == Target.STOP && (vm.screen == Screen.SEARCH || vm.screen == Screen.RESULTS)
    LaunchedEffect(adding) { if (!adding && s != null) map.follow(true) }
    val onResults = (s == null || adding) && vm.screen == Screen.RESULTS
    val places = if (onResults) vm.found.value.orEmpty() else emptyList()
    LaunchedEffect(places, vm.pointed) {
        map.setMarkers(places.mapIndexed { i, p -> Marker(p.at, if (i == vm.pointed) "place-on" else "place", "${i + 1}", "place:$i") }.sortedBy { it.icon == "place-on" })
    }
    LaunchedEffect(vm.toFit) {
        val l = vm.toFit?.takeIf { it.isNotEmpty() } ?: return@LaunchedEffect
        fun px(v: Int) = with(density) { v.dp.roundToPx() }
        val near = l.take(12).map { it.at } + listOfNotNull(fix?.at?.takeIf { f -> distance(f, l.first().at) < 60_000 })
        if (near.size > 1) map.fit(near, px(50), px(150), px(50), (map.view.height * .42f).toInt() + px(40)) else map.center(near.first())
    }

    // L'écran reste allumé pendant le guidage.
    DisposableEffect(s != null) {
        val w = (context as? Activity)?.window
        if (s != null) w?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose { w?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
    }
    BackHandler(enabled = s != null || vm.station != null || vm.layers || vm.sharing || vm.screen != Screen.MAP) {
        when { vm.sharing -> vm.sharing = false; vm.station != null -> vm.station = null; adding -> vm.back(); s != null && vm.stages -> vm.stages = false; vm.others != null -> vm.closeOthers(); vm.layers -> vm.layers = false; s != null -> NavSession.stop(); vm.screen == Screen.AROUND && vm.stop != null -> vm.openStop(null); else -> vm.back() }
    }

    Box(Modifier.fillMaxSize().background(Nova.Void)) {
        AndroidView({ map.view }, Modifier.fillMaxSize())
        when {
            s != null && !onResults -> NavScreen(s, prefs, following, onStages = { vm.stages = true }, onOthers = { vm.compare() }, onShare = { vm.sharing = true }, onRecenter = { map.follow(true) }, onOverview = {
                fun px(v: Int) = with(density) { v.dp.roundToPx() }
                map.fit(s.route.path.slice(guidance?.along ?: 0.0, s.route.length), px(40), px(200), px(40), px(160))
            })
            vm.screen == Screen.PLAN -> PlanScreen(vm, prefs)
            vm.screen == Screen.JOURNEY -> JourneyScreen(vm)
            vm.screen == Screen.RESULTS -> ResultsScreen(vm) { map.area(with(density) { 130.dp.toPx() }, map.view.height * .58f)?.let(vm::searchHere) }
            vm.screen == Screen.MAP -> HomeScreen(vm, following, free.speed, free.limit, free.inZone, center, compass = { CompassButton({ bearing.doubleValue }, headingUp, following) { map.toggleOrientation() } }, onRecenter = { map.follow(true) })
        }
        if (s != null && vm.stages && !adding) StagesCard(s, Modifier.align(Alignment.BottomCenter), onAdd = { vm.searchFor(Target.STOP) }, onClose = { vm.stages = false })
        if (s != null && vm.others != null && !adding) OthersCard(vm, s, Modifier.align(Alignment.BottomCenter))
        if (adding && vm.screen == Screen.SEARCH) SearchScreen(vm, prefs)
        if (s == null) when (vm.screen) {
            Screen.SEARCH -> SearchScreen(vm, prefs)
            Screen.AROUND -> AroundScreen(vm, center)
            Screen.TRIP -> TripScreen(vm)
            Screen.TRAFFIC -> TrafficScreen(vm, prefs)
            Screen.SETTINGS -> SettingsScreen(vm, prefs)
            else -> Unit
        }
        if (vm.layers && vm.screen == Screen.MAP && s == null) LayersCard(vm, prefs, Modifier.align(Alignment.BottomCenter))
        if (vm.sharing) SharePanel(Modifier.align(Alignment.BottomCenter)) { vm.sharing = false }
        vm.station?.let { StationCard(it, prefs, Modifier.align(Alignment.BottomCenter), onVia = if (s == null) null else ({ vm.station = null; NavSession.addStop(it.place()) }), onGo = { vm.station = null; if (s != null) NavSession.stop(); vm.pickStation(it) }, onClose = { vm.station = null }) }
    }
}

private fun Station.place() = Place(if (charger != null) city else "Station $city", address, at)
fun NovaViewModel.pickStation(s: Station) { clearStops(); go(s.place()) }

@Composable
private fun HomeScreen(vm: NovaViewModel, following: Boolean, speed: Double, limit: Int, zone: Boolean, center: LatLon?, compass: @Composable () -> Unit, onRecenter: () -> Unit) {
    val prefs by Settings.prefs.collectAsStateWithLifecycle()
    Column(Modifier.fillMaxSize().safeDrawingPadding().padding(12.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.size(56.dp).panel(Nova.LineStrong).clickable { vm.settings(Tab.GENERAL) }.semantics { contentDescription = "Réglages" }, contentAlignment = Alignment.Center) { Gear() }
            Row(Modifier.weight(1f).height(56.dp).panel(Nova.Signal.copy(alpha = .35f)).clickable { vm.searchFor(Target.TO) }.padding(horizontal = 18.dp), verticalAlignment = Alignment.CenterVertically) {
                Body("Où allez-vous ?", Modifier.weight(1f), color = Nova.Muted, size = 17.sp)
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Shortcut("Maison") { prefs.home?.let(vm::go) ?: vm.searchFor(Target.HOME) }
            Shortcut("Travail") { prefs.work?.let(vm::go) ?: vm.searchFor(Target.WORK) }
            Shortcut("Horaires") { vm.around(center) }
            Shortcut("Trafic") { vm.open(Screen.TRAFFIC) }
        }
        val news by fr.ynosnava.nova.data.Updater.state.collectAsStateWithLifecycle()
        (news as? fr.ynosnava.nova.data.Updater.State.Available)?.let { n ->
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth().panel(Nova.Signal).clickable { vm.settings(Tab.GENERAL) }.padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Body("Nouvelle version ${n.release.tag.removePrefix("v")}", Modifier.weight(1f), weight = FontWeight.Medium, lines = 1); Strong("Voir", color = Nova.Signal, size = 14.sp)
            }
        }
        if (zone && speed > 6) { Spacer(Modifier.height(8.dp)); RadarStrip(0.0) }
        Spacer(Modifier.height(10.dp))
        Box(Modifier.align(Alignment.End)) { compass() }
        Spacer(Modifier.weight(1f))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
            Column { if (vm.fuelNote.isNotBlank()) Body(vm.fuelNote, color = Nova.Warn, size = 12.sp); if (prefs.showFuel && prefs.charge && vm.chargeNote.isNotBlank()) Body(vm.chargeNote, color = Nova.Warn, size = 12.sp); if (prefs.showRails && vm.railNote.isNotBlank()) Body(vm.railNote, color = Nova.Warn, size = 12.sp); Body("© OpenStreetMap · OpenFreeMap" + if (prefs.satellite) " · IGN" else "", if (prefs.satellite) Modifier.clip(RoundedCornerShape(6.dp)).background(Nova.Void.copy(alpha = .7f)).padding(horizontal = 6.dp, vertical = 2.dp) else Modifier, color = if (prefs.satellite) Nova.Ink else Nova.Muted, size = 10.sp) }
            Spacer(Modifier.weight(1f))
            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                ShareButton { vm.sharing = true }
                Action("Calques") { vm.layers = true }
                if (!following) Action("Recentrer", onClick = onRecenter)
                if (speed > 1.4) SpeedBadge(speed, limit)
            }
        }
    }
}

/** La boussole : l'aiguille rouge montre toujours le nord. Bord cyan quand la carte tourne avec vous. */
@Composable
fun CompassButton(bearing: () -> Double, headingUp: Boolean, centered: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.size(52.dp).clip(CircleShape).background(Nova.Panel.copy(alpha = .97f)).border(if (headingUp) 2.dp else 1.dp, if (headingUp) Nova.Signal else Nova.LineStrong, CircleShape).clickable(onClick = onClick)
            .semantics { contentDescription = if (headingUp) "Boussole : la carte suit votre orientation. Toucher pour le nord en haut" else if (centered) "Boussole : nord en haut. Toucher pour suivre votre orientation" else "Boussole : toucher pour remettre le nord en haut" },
        contentAlignment = Alignment.Center,
    ) {
        androidx.compose.foundation.Canvas(Modifier.size(34.dp)) {
            val c = size.width / 2; val u = size.width / 34f
            fun half(tip: Float) = androidx.compose.ui.graphics.Path().apply { moveTo(c, tip); lineTo(c + 5.5f * u, c); lineTo(c - 5.5f * u, c); close() }
            rotate(-bearing().toFloat()) { drawPath(half(2 * u), Nova.Offline); drawPath(half(size.height - 2 * u), Color(0xFF7C8099)); drawCircle(Nova.Panel, 2f * u) }
        }
    }
}

@Composable
private fun Gear() = androidx.compose.foundation.Canvas(Modifier.size(24.dp)) {
    val u = size.width / 24f; val c = androidx.compose.ui.geometry.Offset(12 * u, 12 * u)
    val pen = androidx.compose.ui.graphics.drawscope.Stroke(2f * u)
    for (i in 0 until 8) rotate(i * 45f) { drawLine(Nova.Ink, androidx.compose.ui.geometry.Offset(12 * u, 1.8f * u), androidx.compose.ui.geometry.Offset(12 * u, 5f * u), 3.6f * u, androidx.compose.ui.graphics.StrokeCap.Round) }
    drawCircle(Nova.Ink, 6.6f * u, c, style = pen); drawCircle(Nova.Ink, 2.4f * u, c, style = pen)
}

/** Ce que montre la carte : le fond, puis ce qu'on pose dessus. */
@Composable
private fun LayersCard(vm: NovaViewModel, prefs: fr.ynosnava.nova.data.Prefs, modifier: Modifier) = Column(modifier.navigationBarsPadding().padding(12.dp).fillMaxWidth().panel(Nova.LineStrong).padding(16.dp)) {
    Row(verticalAlignment = Alignment.CenterVertically) { Strong("Calques", Modifier.weight(1f), size = 17.sp); Action("Fermer", color = Nova.Muted) { vm.layers = false } }
    Spacer(Modifier.height(12.dp))
    Body("Fond", color = Nova.Muted, size = 13.sp)
    Spacer(Modifier.height(6.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Chip("Plan", !prefs.satellite) { Settings.update { it.copy(satellite = false) } }
        Chip("Satellite", prefs.satellite) { Settings.update { it.copy(satellite = true) } }
    }
    Spacer(Modifier.height(14.dp))
    Body("Par-dessus", color = Nova.Muted, size = 13.sp)
    Spacer(Modifier.height(6.dp))
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Chip("Carburants et bornes", prefs.showFuel) { Settings.update { it.copy(showFuel = !it.showFuel) } }
        Chip("Métro, RER, trains, trams", prefs.showRails) { Settings.update { it.copy(showRails = !it.showRails) } }
    }
    if (prefs.showRails) { Spacer(Modifier.height(10.dp)); Body(when { vm.railNote.isNotBlank() -> vm.railNote; vm.tracks.isEmpty() -> "Chargement des lignes..."; else -> "Lignes d'Île-de-France." }, color = if (vm.railNote.isNotBlank()) Nova.Warn else Nova.Muted, size = 13.sp) }
    if (prefs.satellite) { Spacer(Modifier.height(6.dp)); Body("Photos aériennes de l'IGN, en France. Elles consomment plus de données.", color = Nova.Muted, size = 13.sp) }
}

@Composable
private fun Shortcut(label: String, onClick: () -> Unit) = Box(Modifier.heightIn(min = 44.dp).clip(Nova.Button).background(Nova.Panel.copy(alpha = .95f)).border(1.dp, Nova.LineStrong, Nova.Button).clickable(onClick = onClick).padding(horizontal = 10.dp), contentAlignment = Alignment.Center) {
    Body(label, size = 13.sp, weight = FontWeight.Medium)
}

/** La limitation, et juste dessous la vitesse. Rouge dès qu'on dépasse. */
@Composable
fun SpeedBadge(speed: Double, limit: Int) {
    val kmh = (speed * 3.6).roundToInt()
    val over = limit > 0 && kmh > limit + 2
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.semantics { contentDescription = "Vitesse $kmh kilomètres heure" + if (limit > 0) ", limite $limit" else "" }) {
        if (limit > 0) Box(Modifier.size(62.dp).background(Nova.Panel, CircleShape).border(3.5.dp, Nova.Offline, CircleShape), contentAlignment = Alignment.Center) {
            Strong("$limit", size = if (limit > 99) 19.sp else 23.sp)
        }
        if (limit > 0) Spacer(Modifier.height(6.dp))
        Column(Modifier.widthIn(min = 72.dp).clip(RoundedCornerShape(14.dp)).background(if (over) Nova.Over else Nova.Panel).border(1.dp, if (over) Nova.Offline else Nova.LineStrong, RoundedCornerShape(14.dp)).padding(horizontal = 10.dp, vertical = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Strong("$kmh", color = if (over) Nova.Offline else Nova.Ink, size = 28.sp)
            Body("km/h", color = if (over) Nova.Ink else Nova.Muted, size = 11.sp)
        }
    }
}

@Composable
private fun StationCard(s: Station, prefs: fr.ynosnava.nova.data.Prefs, modifier: Modifier, onVia: (() -> Unit)?, onGo: () -> Unit, onClose: () -> Unit) = Column(modifier.navigationBarsPadding().padding(12.dp).fillMaxWidth().panel(Nova.LineStrong).padding(16.dp)) {
    val c = s.charger
    Body(if (c != null) s.city else s.address.ifBlank { "Station-service" }, size = 17.sp, weight = FontWeight.SemiBold)
    Body(if (c != null) s.address else s.city, color = Nova.Muted)
    Spacer(Modifier.height(10.dp))
    if (c != null) {
        for (p in c.points.take(5)) Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Body(p.label + " · " + p.plugNames.ifBlank { "Prise non précisée" }, weight = FontWeight.Medium)
                Body(if (p.count > 1) "${p.count} points de charge" else "1 point de charge", color = Nova.Muted, size = 12.sp)
                if (p.fees.isNotEmpty()) Body(p.fees, color = Nova.Muted, size = 12.sp)
            }
            Spacer(Modifier.width(10.dp))
            p.price?.let { Strong(it, color = Color(fr.ynosnava.nova.map.tint(prefs.chargeRange.level(p.high!!), Nova.skin))) } ?: Body("Prix non publié", color = Nova.Muted, size = 13.sp)
        }
        if (c.notes.isNotEmpty()) Body(c.notes, Modifier.padding(top = 6.dp), size = 13.sp)
        val day = runCatching { java.time.LocalDate.parse(c.day) }.getOrNull()
        if (day != null && c.points.any { it.high != null }) Body("Prix du kWh sans abonnement, relevé le " + day.format(java.time.format.DateTimeFormatter.ofPattern("d MMMM yyyy", java.util.Locale.FRANCE)) + ".", Modifier.padding(top = 4.dp), color = if (day.isBefore(java.time.LocalDate.now().minusDays(31))) Nova.Warn else Nova.Muted, size = 12.sp)
    }
    for (f in Fuel.entries) {
        val p = s.price(f)
        if (p == null && f !in s.out) continue
        val on = f in prefs.fuels
        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Body(f.label, color = if (on) Nova.Signal else Nova.Ink)
                if (p == null) s.outSince[f]?.let { d -> runCatching { java.time.LocalDate.parse(d) }.getOrNull() }?.let { d -> Body("Déclaré vide depuis le " + d.format(java.time.format.DateTimeFormatter.ofPattern("d MMMM yyyy", java.util.Locale.FRANCE)), color = Nova.Muted, size = 12.sp) }
                s.updated[f]?.takeIf { p != null }?.let { d -> runCatching { java.time.LocalDate.parse(d) }.getOrNull() }?.let { d ->
                    val days = java.time.temporal.ChronoUnit.DAYS.between(d, java.time.LocalDate.now())
                    Body(when { days <= 0 -> "Prix du jour"; days == 1L -> "Prix d'hier"; else -> "Prix d'il y a $days jours" }, color = if (days > 31) Nova.Warn else Nova.Muted, size = 12.sp)
                }
            }
            if (p != null) Strong("$p €", color = Color(fr.ynosnava.nova.map.tint(prefs.range(f).level(s.prices.getValue(f)), Nova.skin))) else Body("En rupture", color = Nova.Offline, size = 14.sp)
        }
    }
    Spacer(Modifier.height(12.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { if (onVia != null) Action("Y passer", Modifier.weight(1f), filled = true, onClick = onVia); Action("Y aller", Modifier.weight(1f), filled = onVia == null, onClick = onGo); Action("Fermer", color = Nova.Muted, onClick = onClose) }
}
