package fr.ynosnava.nova.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import fr.ynosnava.nova.core.*
import fr.ynosnava.nova.data.Prefs
import fr.ynosnava.nova.data.Settings
import fr.ynosnava.nova.map.Icons
import fr.ynosnava.nova.nav.NavSession
import fr.ynosnava.nova.nav.NavState
import java.time.LocalTime
import java.time.format.DateTimeFormatter

val HM: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")

@Composable
fun NavScreen(s: NavState, prefs: Prefs, following: Boolean, onRecenter: () -> Unit, onOverview: () -> Unit, onStages: () -> Unit, onOthers: () -> Unit, onShare: () -> Unit) {
    val g = s.guidance
    Column(Modifier.fillMaxSize().safeDrawingPadding().padding(10.dp)) {
        Banner(s)
        val limit = g?.limit ?: 0
        val sign = g?.next?.sign
        if (s.route.mode == TravelMode.CAR && g != null) {
            if (sign != null && g.nextDistance < (if (limit >= 90) 2000 else 500)) { Spacer(Modifier.height(8.dp)); RoadSign(sign) }
            g.hazard?.let { Spacer(Modifier.height(8.dp)); RadarStrip(it) }
            g.nextToll?.takeIf { it < 3000 }?.let { Spacer(Modifier.height(8.dp)); Strip("Péage", formatDistance(it), Nova.Ink) }
        }
        Spacer(Modifier.weight(1f))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                ShareButton(onShare)
                Action("Itinéraires", color = Nova.Ink, onClick = onOthers)
                Action("Étapes", color = Nova.Ink, onClick = onStages)
                if (!following) Action("Recentrer", filled = true, onClick = onRecenter) else Action("Vue d'ensemble", color = Nova.Ink, onClick = onOverview)
            }
            Spacer(Modifier.weight(1f))
            SpeedBadge(s.speed, limit)
        }
        Spacer(Modifier.height(10.dp))
        s.stops.firstOrNull()?.let { next ->
            val to = s.route.stops.getOrNull(s.route.stops.size - s.stops.size)?.minus(g?.along ?: 0.0)
            Row(Modifier.fillMaxWidth().panel().clickable(onClick = onStages).padding(horizontal = 18.dp, vertical = 11.dp), verticalAlignment = Alignment.CenterVertically) {
                Body(if (s.stops.size > 1) "Étape, puis ${s.stops.size - 1} autre${if (s.stops.size > 2) "s" else ""}" else "Étape", color = Nova.Muted, size = 13.sp)
                Spacer(Modifier.width(10.dp)); Body(next.name, Modifier.weight(1f), weight = FontWeight.SemiBold, lines = 1)
                if (to != null) { Spacer(Modifier.width(10.dp)); Strong(formatDistance(to.coerceAtLeast(0.0)), size = 14.sp, color = Nova.Signal) }
            }
            Spacer(Modifier.height(8.dp))
        }
        BottomBar(s, prefs)
    }
}

@Composable
private fun Banner(s: NavState) {
    val g = s.guidance
    Column(Modifier.fillMaxWidth().panel(Nova.Signal.copy(alpha = .35f)).padding(14.dp)) {
        val status = when { s.rerouting -> "Nouvel itinéraire…"; s.problem != null -> s.problem; g == null -> "En attente du GPS…"; g.arrived -> "Vous êtes arrivé"; else -> null }
        if (status != null) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TurnIcon(if (g?.arrived == true) Turn.ARRIVE else Turn.STRAIGHT, null, 48.dp, if (s.problem != null) Nova.Offline else Nova.Signal)
                Spacer(Modifier.width(14.dp))
                Column { Body(status, size = 20.sp, weight = FontWeight.SemiBold); if (g?.arrived == true) Body(s.destination.name, color = Nova.Muted) }
            }
            return@Column
        }
        val next = g?.next ?: return@Column
        Row(verticalAlignment = Alignment.CenterVertically) {
            TurnIcon(next.turn, next.roundaboutExit, 60.dp, ring = next.ring)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Strong(formatDistance(g.nextDistance), size = 30.sp, color = Nova.Signal)
                Body(next.headline, size = 20.sp, weight = FontWeight.SemiBold, lines = 2)
            }
        }
        g.lanes?.let { Spacer(Modifier.height(10.dp)); LaneRow(it.lanes) }
        g.afterNext?.let {
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) { Body("Puis", color = Nova.Muted, size = 14.sp); Spacer(Modifier.width(8.dp)); TurnIcon(it.turn, it.roundaboutExit, 24.dp, Nova.Muted, ring = it.ring); Spacer(Modifier.width(8.dp)); Body(it.headline, color = Nova.Muted, size = 14.sp, lines = 1) }
        }
    }
}

@Composable
private fun LaneRow(lanes: List<Lane>) {
    val h = with(LocalDensity.current) { 46.dp.roundToPx() }
    val bmp = remember(lanes, h, Nova.skin) { Icons.lanes(lanes, h).asImageBitmap() }
    Image(bmp, "Voie à suivre : " + lanes.mapIndexedNotNull { i, l -> if (l.good) "${i + 1}" else null }.joinToString(", ") + " sur ${lanes.size}", Modifier.height(46.dp))
}

/** La direction à prendre : une carte de l'appli, au liseré bleu sur autoroute, jaune ailleurs. */
@Composable
fun RoadSign(sign: Sign) {
    val accent = Color(if (sign.isMotorway) Nova.skin.motorway else Nova.skin.road)
    Row(Modifier.panel(accent.copy(alpha = .5f)).height(IntrinsicSize.Min), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.width(5.dp).fillMaxHeight().background(accent))
        Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                sign.exit?.let { Body("Sortie $it", color = Nova.Muted, size = 14.sp, weight = FontWeight.Medium) }
                sign.refs.take(2).forEach { Strong(it, color = accent, size = 16.sp) }
            }
            sign.towards.take(3).forEach { Body(it, size = 16.sp, weight = FontWeight.SemiBold, lines = 1) }
        }
    }
}

@Composable
fun RadarStrip(distance: Double) = Row(Modifier.clip(Nova.Button).background(Nova.Panel).border(1.dp, Color(Nova.skin.police).copy(alpha = .8f), Nova.Button).padding(start = 8.dp, end = 14.dp, top = 6.dp, bottom = 6.dp).semantics(mergeDescendants = true) { contentDescription = "Zone radar" }, verticalAlignment = Alignment.CenterVertically) {
    val size = with(LocalDensity.current) { 30.dp.roundToPx() }
    Image(remember(size) { Icons.radar(size).asImageBitmap() }, null, Modifier.size(30.dp))
    Spacer(Modifier.width(10.dp)); Strong(if (distance > 0) formatDistance(distance) else "En cours", size = 15.sp)
}

@Composable
private fun Strip(label: String, value: String, color: Color) = Row(Modifier.clip(Nova.Button).background(Nova.Panel).border(1.dp, color.copy(alpha = .7f), Nova.Button).padding(horizontal = 14.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
    Body(label, color = color, weight = FontWeight.SemiBold); Spacer(Modifier.width(12.dp)); Strong(value, size = 14.sp)
}

@Composable
private fun BottomBar(s: NavState, prefs: Prefs) {
    val g = s.guidance
    val left = g?.remainingTime ?: s.route.duration
    Row(Modifier.fillMaxWidth().panel().padding(start = 18.dp, end = 10.dp, top = 10.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Strong(formatDuration(left), size = 24.sp, color = Nova.Online)
            Body("${formatDistance(g?.remainingDistance ?: s.route.length)} · arrivée ${LocalTime.now().plusSeconds(left.toLong()).format(HM)}", color = Nova.Muted, size = 14.sp)
        }
        Action(if (prefs.voice) "Voix" else "Muet", color = if (prefs.voice) Nova.Signal else Nova.Muted) { Settings.update { it.copy(voice = !it.voice) } }
        Spacer(Modifier.width(8.dp))
        Action(if (g?.arrived == true) "Terminer" else "Arrêter", color = Nova.Offline) { NavSession.stop() }
    }
}

/** Les étapes qui restent, à réordonner, retirer ou compléter sans arrêter le guidage. */
@Composable
fun StagesCard(s: NavState, modifier: Modifier, onAdd: () -> Unit, onClose: () -> Unit) = Column(modifier.navigationBarsPadding().padding(12.dp).fillMaxWidth().panel(Nova.LineStrong).padding(12.dp)) {
    val points = s.stops + s.destination
    Row(Modifier.padding(start = 6.dp), verticalAlignment = Alignment.CenterVertically) { Strong("Étapes", Modifier.weight(1f), size = 17.sp); Action("Fermer", color = Nova.Muted, onClick = onClose) }
    Spacer(Modifier.height(8.dp))
    StageList(points.mapIndexed { i, p -> Stage(if (i == points.lastIndex) "À" else "${i + 1}", p.name, points.size > 1) }, null,
        onMove = { a, b -> NavSession.revise(Stops.move(points, a, b)) }, onRemove = { i -> NavSession.revise(points.filterIndexed { k, _ -> k != i }) })
    if (s.stops.size < Stops.MAX) AddStage(onClick = onAdd)
    if (s.rerouting) Body("Nouvel itinéraire…", Modifier.padding(start = 10.dp, top = 4.dp), color = Nova.Muted, size = 13.sp)
}

/** Les autres itinéraires en bleu foncé sur la carte, comparés à celui que l'on suit. */
@Composable
fun OthersCard(vm: NovaViewModel, s: NavState, modifier: Modifier) = Column(modifier.navigationBarsPadding().padding(12.dp).fillMaxWidth().panel(Nova.LineStrong).padding(12.dp)) {
    val load = vm.others ?: return@Column
    val left = s.guidance?.remainingTime ?: s.route.duration
    Row(Modifier.padding(start = 6.dp), verticalAlignment = Alignment.CenterVertically) { Strong("Itinéraires", Modifier.weight(1f), size = 17.sp); Action("Fermer", color = Nova.Muted) { vm.closeOthers() } }
    Spacer(Modifier.height(8.dp))
    Choice("Actuel", s.route, left, s.guidance?.remainingDistance ?: s.route.length, null, vm.other == 0) { vm.other = 0 }
    Status(load, "Aucun autre itinéraire d'ici.") { list ->
        list.forEachIndexed { i, r -> Spacer(Modifier.height(8.dp)); Choice(null, r, r.duration, r.length, ((r.duration - left) / 60).let { Math.round(it).toInt() }, vm.other == i + 1) { vm.other = i + 1 } }
    }
    if (vm.other > 0) { Spacer(Modifier.height(10.dp)); Action("Prendre celui-ci", Modifier.fillMaxWidth(), filled = true) { vm.takeOther() } }
}

@Composable
private fun Choice(tag: String?, r: Route, time: Double, length: Double, gap: Int?, on: Boolean, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().clip(Nova.Card).background(if (on) Nova.Fill.copy(alpha = if (Nova.skin.light) .3f else .10f) else Color.Transparent).border(1.dp, if (on) Nova.Signal else Nova.LineStrong, Nova.Card).clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically,
) {
    Column(Modifier.weight(1f)) {
        Strong(formatDuration(time), size = 18.sp)
        val toll = if (r.mode != TravelMode.CAR) null else if (r.hasTollRoad) "péage" else "sans péage"
        Body(listOfNotNull(tag, r.via.takeIf { it.isNotBlank() }?.let { "par $it" }, toll).joinToString(" · "), color = Nova.Muted, size = 13.sp, lines = 1)
    }
    Column(horizontalAlignment = Alignment.End) {
        if (gap != null) Strong(if (gap == 0) "pareil" else if (gap > 0) "+$gap min" else "−${-gap} min", size = 15.sp, color = if (gap > 0) Nova.Warn else Nova.Online)
        Body(formatDistance(length), color = Nova.Muted, size = 13.sp)
    }
}
