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
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.TimeInput
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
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
                    Chip("Sans péage", prefs.options.avoidTolls) { vm.options { it.copy(avoidTolls = !it.avoidTolls) } }
                    Chip("Sans autoroute", prefs.options.avoidHighways) { vm.options { it.copy(avoidHighways = !it.avoidHighways) } }
                    Chip("Sans ferry", prefs.options.avoidFerries) { vm.options { it.copy(avoidFerries = !it.avoidFerries) } }
                }
                TravelMode.TRANSIT -> Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Chip(vm.time?.let { (if (vm.arriveBy) "Arriver à " else "Partir à ") + it.hm() } ?: "Partir maintenant", vm.time != null) { picking = true }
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
                else Status(vm.routes, "Aucun itinéraire.") { list -> list.forEachIndexed { i, r -> RouteCard(r, i == vm.selected, i == 0) { vm.selected = i } } }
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
    Mono(seconds?.let(::formatDuration) ?: "–", color = if (on) Nova.OnFill else Nova.Muted, size = 12.sp)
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
private fun RouteCard(r: Route, on: Boolean, fastest: Boolean, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().clip(Nova.Card).background(if (on) Nova.Fill.copy(alpha = if (Nova.skin.light) .3f else .10f) else Color.Transparent).border(1.dp, if (on) Nova.Signal else Nova.LineStrong, Nova.Card).clickable(onClick = onClick).padding(14.dp), verticalAlignment = Alignment.CenterVertically,
) {
    Column(Modifier.weight(1f)) {
        Mono(formatDuration(r.duration), size = 22.sp, color = if (fastest) Nova.Online else Nova.Ink)
        Body(if (r.via.isBlank()) "" else "par ${r.via}", color = Nova.Muted, size = 14.sp, lines = 1)
        val facts = buildList {
            if (r.mode == TravelMode.CAR) add(if (r.tolls.isNotEmpty()) "Péage" else if (r.hasTollRoad) "Route à péage" else "Sans péage")
            if (r.hasFerry) add("Ferry")
        }
        if (facts.isNotEmpty()) Body(facts.joinToString(" · "), color = if (r.hasTollRoad) Nova.Warn else Nova.Muted, size = 13.sp)
    }
    Column(horizontalAlignment = Alignment.End) { Mono(formatDistance(r.length), size = 16.sp); Body("arrivée ${LocalTime.now().plusSeconds(r.duration.toLong()).format(HM)}", color = Nova.Muted, size = 13.sp) }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun JourneyCard(j: Journey, onClick: () -> Unit) = Column(Modifier.fillMaxWidth().clip(Nova.Card).background(Nova.Raised.copy(alpha = .6f)).border(1.dp, if (j.blocked) Nova.Offline.copy(alpha = .7f) else Nova.LineStrong, Nova.Card).clickable(onClick = onClick).padding(14.dp)) {
    Row(verticalAlignment = Alignment.CenterVertically) { Mono("${j.start.hm()} → ${j.end.hm()}", Modifier.weight(1f), size = 17.sp); Mono(formatDuration(j.duration.seconds.toDouble()), color = Nova.Online, size = 17.sp) }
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TimeDialog(vm: NovaViewModel, close: () -> Unit) {
    val now = LocalTime.now()
    val state = rememberTimePickerState(now.hour, now.minute, true)
    var arrive by remember { mutableStateOf(vm.arriveBy) }
    var tomorrow by remember { mutableStateOf(false) }
    Dialog(close) {
        Column(Modifier.panel(Nova.LineStrong).padding(18.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Chip("Partir à", !arrive) { arrive = false }; Chip("Arriver à", arrive) { arrive = true } }
            Spacer(Modifier.height(14.dp))
            TimeInput(state)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Chip("Aujourd'hui", !tomorrow) { tomorrow = false }; Chip("Demain", tomorrow) { tomorrow = true } }
            Spacer(Modifier.height(16.dp))
            Action("Valider", Modifier.fillMaxWidth(), filled = true) { vm.schedule(LocalDate.now().plusDays(if (tomorrow) 1 else 0).atTime(state.hour, state.minute).atZone(ZONE).toInstant(), arrive); close() }
            Spacer(Modifier.height(8.dp))
            Action("Partir maintenant", Modifier.fillMaxWidth(), color = Nova.Muted) { vm.schedule(null, false); close() }
        }
    }
}
