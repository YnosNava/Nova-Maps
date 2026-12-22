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
fun NavScreen(s: NavState, prefs: Prefs, following: Boolean, onRecenter: () -> Unit, onOverview: () -> Unit) {
    val g = s.guidance
    Column(Modifier.fillMaxSize().safeDrawingPadding().padding(10.dp)) {
        Banner(s)
        val limit = g?.limit ?: 0
        val sign = g?.next?.sign
        if (s.route.mode == TravelMode.CAR && g != null) {
            if (sign != null && g.nextDistance < (if (limit >= 90) 2000 else 500)) { Spacer(Modifier.height(8.dp)); RoadSign(sign) }
            g.hazard?.let { Spacer(Modifier.height(8.dp)); DangerStrip(it) }
            g.nextToll?.takeIf { it < 3000 }?.let { Spacer(Modifier.height(8.dp)); Strip("Péage", formatDistance(it), Color.White) }
        }
        Spacer(Modifier.weight(1f))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!following) Action("Recentrer", filled = true, onClick = onRecenter) else Action("Vue d'ensemble", color = Nova.Ink, onClick = onOverview)
            }
            Spacer(Modifier.weight(1f))
            SpeedBadge(s.speed, limit)
        }
        Spacer(Modifier.height(10.dp))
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
            TurnIcon(next.turn, next.roundaboutExit, 60.dp)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Mono(formatDistance(g.nextDistance), size = 30.sp, color = Nova.Signal)
                Body(next.headline, size = 20.sp, weight = FontWeight.SemiBold, lines = 2)
            }
        }
        g.lanes?.let { Spacer(Modifier.height(10.dp)); LaneRow(it.lanes) }
        g.afterNext?.let {
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) { Body("Puis", color = Nova.Muted, size = 14.sp); Spacer(Modifier.width(8.dp)); TurnIcon(it.turn, it.roundaboutExit, 24.dp, Nova.Muted); Spacer(Modifier.width(8.dp)); Body(it.headline, color = Nova.Muted, size = 14.sp, lines = 1) }
        }
    }
}

@Composable
private fun LaneRow(lanes: List<Lane>) {
    val h = with(LocalDensity.current) { 46.dp.roundToPx() }
    val bmp = remember(lanes, h) { Icons.lanes(lanes, h).asImageBitmap() }
    Image(bmp, "Voie à suivre : " + lanes.mapIndexedNotNull { i, l -> if (l.good) "${i + 1}" else null }.joinToString(", ") + " sur ${lanes.size}", Modifier.height(46.dp))
}

/** Le panneau de direction, bleu sur autoroute, vert ailleurs, comme au bord de la route. */
@Composable
fun RoadSign(sign: Sign) = Row(
    Modifier.clip(RoundedCornerShape(8.dp)).background(if (sign.isMotorway) Color(0xFF1D4FA3) else Color(0xFF14653A)).border(2.dp, Color.White, RoundedCornerShape(8.dp)).padding(horizontal = 12.dp, vertical = 8.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    Column {
        sign.exit?.let { Body("Sortie $it", color = Color.White, size = 13.sp, weight = FontWeight.SemiBold); Spacer(Modifier.height(4.dp)) }
        Row(verticalAlignment = Alignment.CenterVertically) {
            sign.refs.take(2).forEach { r -> Box(Modifier.padding(end = 8.dp).clip(RoundedCornerShape(4.dp)).background(if (r.startsWith("A") || r.startsWith("N")) Color(0xFFC62828) else Color(0xFFF7D046)).padding(horizontal = 6.dp, vertical = 2.dp)) { Mono(r, color = if (r.startsWith("A") || r.startsWith("N")) Color.White else Color.Black, size = 14.sp) } }
            Column { sign.towards.take(3).forEach { Body(it, color = Color.White, size = 16.sp, weight = FontWeight.SemiBold, lines = 1) } }
        }
    }
}

@Composable
fun DangerStrip(distance: Double) = Strip("Zone de danger", if (distance > 0) formatDistance(distance) else "Restez vigilant", Nova.Warn)

@Composable
private fun Strip(label: String, value: String, color: Color) = Row(Modifier.clip(Nova.Button).background(Nova.Panel).border(1.dp, color.copy(alpha = .7f), Nova.Button).padding(horizontal = 14.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
    Body(label, color = color, weight = FontWeight.SemiBold); Spacer(Modifier.width(12.dp)); Mono(value, size = 14.sp)
}

@Composable
private fun BottomBar(s: NavState, prefs: Prefs) {
    val g = s.guidance
    val left = g?.remainingTime ?: s.route.duration
    Row(Modifier.fillMaxWidth().panel().padding(start = 18.dp, end = 10.dp, top = 10.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Mono(formatDuration(left), size = 24.sp, color = Nova.Online)
            Body("${formatDistance(g?.remainingDistance ?: s.route.length)} · arrivée ${LocalTime.now().plusSeconds(left.toLong()).format(HM)}", color = Nova.Muted, size = 14.sp)
        }
        Action(if (prefs.voice) "Voix" else "Muet", color = if (prefs.voice) Nova.Signal else Nova.Muted) { Settings.update { it.copy(voice = !it.voice) } }
        Spacer(Modifier.width(8.dp))
        Action(if (g?.arrived == true) "Terminer" else "Arrêter", color = Nova.Offline) { NavSession.stop() }
    }
}
