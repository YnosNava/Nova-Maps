package fr.ynosnava.nova.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import fr.ynosnava.nova.core.*
import fr.ynosnava.nova.data.Prefs
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

val ZONE: ZoneId get() = ZoneId.systemDefault()
fun Instant.hm(): String = atZone(ZONE).format(HM)

@Composable
fun PlanScreen(vm: NovaViewModel, prefs: Prefs) {
    var picking by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().safeDrawingPadding().padding(10.dp)) {
        Column(Modifier.fillMaxWidth().panel().padding(6.dp)) {
            val points = vm.points()
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) {
                    StageList(
                        points.mapIndexed { i, p -> Stage(when (i) { 0 -> "De"; points.lastIndex -> "À"; else -> "$i" }, p?.name ?: "Ma position", i > 0 && points.size > 2) },
                        // Une étape se retire ou se déplace ; seuls les deux bouts se rechoisissent.
                        onTap = { i -> if (i == 0) vm.searchFor(Target.FROM) else if (i == points.lastIndex) vm.searchFor(Target.TO) },
                        onMove = vm::movePoint, onRemove = vm::removePoint,
                    )
                }
                if (points.size == 2) Action("Inverser", color = Nova.Muted) { vm.swap() }
            }
            if (vm.mode != TravelMode.TRANSIT && vm.stops.size < Stops.MAX) {
                Box(Modifier.fillMaxWidth().padding(horizontal = 10.dp).height(1.dp).background(Nova.Line))
                AddStage { vm.searchFor(Target.STOP) }
            }
        }
        Spacer(Modifier.weight(1f))
        Column(Modifier.fillMaxWidth().fillMaxHeight(if (vm.stops.isEmpty()) .52f else .46f).panel(Nova.LineStrong).padding(12.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for (m in TravelMode.entries) ModeTab(m, m == vm.mode, vm.durations[m], Modifier.weight(1f)) { vm.pickMode(m) }
            }
            Spacer(Modifier.height(10.dp))
            when (vm.mode) {
                TravelMode.CAR -> Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Chip(vm.whenLabel(), vm.time != null) { picking = true }
                    Chip("Sans péage", prefs.options.avoidTolls) { vm.options { it.copy(avoidTolls = !it.avoidTolls) } }
                    Chip("Sans autoroute", prefs.options.avoidHighways) { vm.options { it.copy(avoidHighways = !it.avoidHighways) } }
                    Chip("Sans ferry", prefs.options.avoidFerries) { vm.options { it.copy(avoidFerries = !it.avoidFerries) } }
                }
                TravelMode.TRANSIT -> Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Chip(vm.whenLabel(), vm.time != null) { picking = true }
                    Chip("Accès à vélo", vm.withBike) { vm.bike(!vm.withBike) }
                    Chip("Options", prefs.swaps.active) { vm.settings(Tab.TRANSIT) }
                }
                else -> Unit
            }
            Spacer(Modifier.height(8.dp))
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (vm.mode == TravelMode.TRANSIT) Status(vm.journeys, "Aucun trajet à cette heure.") { list ->
                    if (vm.journeys.busy) Body("Remplacements en cours…", color = Nova.Muted, size = 13.sp)
                    list.forEach { JourneyCard(it) { vm.openJourney(it) } }
                }
                else Status(vm.routes, "Aucun itinéraire.") { list -> list.forEachIndexed { i, r -> RouteCard(r, i == vm.selected, i == 0, vm.arriveBy && vm.time != null) { vm.selected = i } }
                    list.getOrNull(vm.selected)?.takeIf { it.mode == TravelMode.CAR }?.let { HourStrip(it) { at -> vm.schedule(at, false) } } }
            }
            if (vm.mode != TravelMode.TRANSIT) { Spacer(Modifier.height(10.dp)); Action("Démarrer", Modifier.fillMaxWidth(), filled = true, enabled = vm.routes.value?.isNotEmpty() == true) { vm.start() } }
        }
    }
    if (picking) TimeDialog(vm) { picking = false }
}

@Composable
private fun ModeTab(m: TravelMode, on: Boolean, seconds: Double?, modifier: Modifier, onClick: () -> Unit) = Column(
    modifier.clip(Nova.Button).background(if (on) Nova.Fill else Nova.Raised).clickable(onClick = onClick).padding(vertical = 9.dp, horizontal = 3.dp), horizontalAlignment = Alignment.CenterHorizontally,
) {
    Body(m.label, color = if (on) Nova.OnFill else Nova.Ink, size = 12.sp, weight = FontWeight.SemiBold, lines = 1)
    Strong(seconds?.let(::formatDuration) ?: "–", color = if (on) Nova.OnFill else Nova.Muted, size = 12.sp)
}

/** Chargement, erreur, vide ou contenu : toujours dit en clair. */
@Composable
fun <T> Status(load: Load<List<T>>, empty: String, content: @Composable (List<T>) -> Unit) {
    val v = load.value
    when {
        !v.isNullOrEmpty() -> content(v)
        load.busy -> Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) { CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp); Spacer(Modifier.width(12.dp)); Body("Recherche…", color = Nova.Muted) }
        load.error != null -> Body(load.error, Modifier.padding(12.dp), color = Nova.Offline)
        v != null -> Body(empty, Modifier.padding(12.dp), color = Nova.Muted)
    }
}

@Composable
private fun RouteCard(r: Route, on: Boolean, fastest: Boolean, arriveBy: Boolean, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().clip(Nova.Card).background(if (on) Nova.Fill.copy(alpha = if (Nova.skin.light) .3f else .10f) else Color.Transparent).border(1.dp, if (on) Nova.Signal else Nova.LineStrong, Nova.Card).clickable(onClick = onClick).padding(14.dp), verticalAlignment = Alignment.CenterVertically,
) {
    Column(Modifier.weight(1f)) {
        Row(verticalAlignment = Alignment.Bottom) {
            Strong(formatDuration(r.duration), Modifier.alignByBaseline(), size = 22.sp, color = if (fastest) Nova.Online else Nova.Ink)
            if (r.margin > 0) Body(Traffic.formatMargin(r.margin), Modifier.padding(start = 6.dp).alignByBaseline(), color = Nova.Muted, size = 13.sp, lines = 1)
        }
        Body(if (r.via.isBlank()) "" else "par ${r.via}", color = Nova.Muted, size = 14.sp, lines = 1)
        val jam = (r.jam / 60).toInt()
        if (r.mode == TravelMode.CAR && jam > 0) Body("dont $jam min de trafic habituel", color = Nova.Muted, size = 13.sp)
        val facts = buildList {
            if (r.mode == TravelMode.CAR) add(if (r.tolls.isNotEmpty()) "Péage" else if (r.hasTollRoad) "Route à péage" else "Sans péage")
            if (r.hasFerry) add("Ferry")
        }
        if (facts.isNotEmpty()) Body(facts.joinToString(" · "), color = if (r.hasTollRoad) Nova.Warn else Nova.Muted, size = 13.sp)
    }
    Column(horizontalAlignment = Alignment.End) { Strong(formatDistance(r.length), size = 16.sp); 
        val go = Instant.ofEpochMilli(if (r.start > 0) r.start else System.currentTimeMillis())
        Body(if (arriveBy && r.mode == TravelMode.CAR) "partir à ${go.hm()}" else "arrivée ${go.plusSeconds(r.duration.toLong()).hm()}", color = Nova.Muted, size = 13.sp)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun JourneyCard(j: Journey, onClick: () -> Unit) = Column(Modifier.fillMaxWidth().clip(Nova.Card).background(Nova.Raised.copy(alpha = .6f)).border(1.dp, if (j.blocked) Nova.Offline.copy(alpha = .7f) else Nova.LineStrong, Nova.Card).clickable(onClick = onClick).padding(14.dp)) {
    Row(verticalAlignment = Alignment.CenterVertically) { Strong("${j.start.hm()} → ${j.end.hm()}", Modifier.weight(1f), size = 17.sp); Strong(formatDuration(j.duration.seconds.toDouble()), color = Nova.Online, size = 17.sp) }
    Spacer(Modifier.height(8.dp))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        j.legs.filter { !it.kind.street || it.duration.toMinutes() >= 2 }.forEach { l -> if (l.kind.street) StreetTag(l) else LineBadge(l.line, l.color, l.textColor, l.kind) }
    }
    if (j.before != null) { Spacer(Modifier.height(8.dp)); Body("Étape remplacée selon vos options", color = Nova.Signal, size = 13.sp) }
    val worst = j.alerts.firstOrNull { it.severity != Severity.INFO }
    if (j.legs.any { it.cancelled }) { Spacer(Modifier.height(8.dp)); Body("Une course de ce trajet est supprimée", color = Nova.Offline, size = 13.sp) }
    else if (worst != null) { Spacer(Modifier.height(8.dp)); Body(worst.title, color = if (worst.severity == Severity.BLOCKING) Nova.Offline else Nova.Warn, size = 13.sp, lines = 2) }
}

@Composable
fun StreetTag(l: Leg) = Box(Modifier.clip(RoundedCornerShape(5.dp)).border(1.dp, Nova.LineStrong, RoundedCornerShape(5.dp)).padding(horizontal = 7.dp, vertical = 5.dp)) {
    Body("${if (l.kind == LegKind.BIKE) "Vélo" else if (l.kind == LegKind.CAR) "Auto" else "Marche"} ${l.duration.toMinutes()} min", color = Nova.Muted, size = 12.sp)
}

/** « Partir demain à 18:00 ». */
private fun NovaViewModel.whenLabel(): String {
    val t = time ?: return "Partir maintenant"
    val day = when (val d = t.atZone(ZONE).toLocalDate()) { LocalDate.now() -> ""; LocalDate.now().plusDays(1) -> "demain "; else -> d.format(DAY) + " " }
    return (if (arriveBy) "Arriver " else "Partir ") + day + "à " + t.hm()
}
private val DAY = java.time.format.DateTimeFormatter.ofPattern("EEEE", java.util.Locale.FRANCE)
private val SHORT_DAY = java.time.format.DateTimeFormatter.ofPattern("EEE d", java.util.Locale.FRANCE)

/** La durée du trajet selon l'heure de départ, sur la journée choisie. Un toucher choisit l'heure. */
@Composable
private fun HourStrip(r: Route, onPick: (Instant) -> Unit) = Column(Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 6.dp)) {
    val start = Instant.ofEpochMilli(r.start).atZone(ZONE)
    val day = start.toLocalDate()
    val hours by produceState(emptyList<Double>(), r.path, day) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { val p = Traffic.Plan(r); (0..23).map { p.at(day.atTime(it, 0).atZone(ZONE).toInstant(), ZONE).duration } }
    }
    if (hours.isEmpty()) return@Column
    val max = hours.max(); val min = hours.min()
    Body("Durée selon l'heure de départ : de ${formatDuration(min)} à ${formatDuration(max)}", color = Nova.Muted, size = 13.sp)
    Spacer(Modifier.height(8.dp))
    Row(Modifier.fillMaxWidth().height(74.dp), horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.Bottom) {
        hours.forEachIndexed { h, s ->
            val at = day.atTime(h, 0).atZone(ZONE).toInstant()
            val past = at.plusSeconds(3600) < Instant.now()
            val color = if (s < min * 1.2) Nova.Online else if (s < min * 1.6) Nova.Warn else Nova.Offline
            Box(Modifier.weight(1f).fillMaxHeight().clickable(enabled = !past) { onPick(maxOf(at, Instant.now())) }.semantics { contentDescription = "Partir à $h h : ${formatDuration(s)}" }, contentAlignment = Alignment.BottomCenter) {
                val shape = RoundedCornerShape(topStart = 3.dp, topEnd = 3.dp)
                Box(Modifier.fillMaxWidth().fillMaxHeight((s / max).toFloat()).clip(shape).background(color.copy(alpha = if (past) .2f else if (h == start.hour) 1f else .55f)).then(if (h == start.hour) Modifier.border(1.5.dp, Nova.Ink, shape) else Modifier))
            }
        }
    }
    Row(Modifier.fillMaxWidth().padding(top = 3.dp), horizontalArrangement = Arrangement.SpaceBetween) { listOf("0 h", "6 h", "12 h", "18 h", "24 h").forEach { Body(it, color = Nova.Muted, size = 11.sp) } }
    Body("Trafic habituel, d'après des statistiques. Ni accident, ni travaux, ni grands départs.", Modifier.padding(top = 4.dp), color = Nova.Muted, size = 12.sp)
}

@Composable
private fun TimeDialog(vm: NovaViewModel, close: () -> Unit) {
    val now = vm.time?.atZone(ZONE)?.toLocalTime() ?: LocalTime.now()
    val today = LocalDate.now()
    var hour by remember { mutableIntStateOf(now.hour) }
    var minute by remember { mutableIntStateOf(now.minute) }
    var arrive by remember { mutableStateOf(vm.arriveBy) }
    var day by remember { mutableStateOf(vm.time?.atZone(ZONE)?.toLocalDate() ?: today) }
    Dialog(close) {
        Column(Modifier.panel(Nova.LineStrong).padding(18.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Chip("Partir à", !arrive) { arrive = false }; Chip("Arriver à", arrive) { arrive = true } }
            Spacer(Modifier.height(14.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Count("heure", hour, 23, Modifier.weight(1f), 2) { hour = it }; Count("minute", minute, 59, Modifier.weight(1f), 2) { minute = it } }
            Spacer(Modifier.height(12.dp))
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) { for (i in 0L..6L) { val d = today.plusDays(i); Chip(if (i == 0L) "Aujourd'hui" else if (i == 1L) "Demain" else d.format(SHORT_DAY), d == day) { day = d } } }
            Spacer(Modifier.height(16.dp))
            Action("Valider", Modifier.fillMaxWidth(), filled = true) { vm.schedule(day.atTime(hour, minute).atZone(ZONE).toInstant(), arrive); close() }
            Spacer(Modifier.height(8.dp))
            Action("Partir maintenant", Modifier.fillMaxWidth(), color = Nova.Muted) { vm.schedule(null, false); close() }
        }
    }
}
