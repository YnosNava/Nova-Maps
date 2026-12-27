package fr.ynosnava.nova.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import fr.ynosnava.nova.core.*
import kotlinx.coroutines.delay
import java.time.Instant

@Composable
fun JourneyScreen(vm: NovaViewModel) {
    val j = vm.journey ?: return
    var now by remember { mutableStateOf(Instant.now()) }
    LaunchedEffect(Unit) { while (true) { delay(15_000); now = Instant.now() } }
    Column(Modifier.fillMaxSize().safeDrawingPadding().padding(10.dp)) {
        Spacer(Modifier.weight(1f))
        Column(Modifier.fillMaxWidth().fillMaxHeight(.62f).panel(Nova.LineStrong)) {
            Row(Modifier.padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Strong("${j.start.hm()} → ${j.end.hm()}", size = 20.sp)
                    Body("${formatDuration(j.duration.seconds.toDouble())} · ${if (j.transfers == 0) "sans correspondance" else "${j.transfers} correspondance${if (j.transfers > 1) "s" else ""}"}", color = Nova.Muted, size = 13.sp)
                }
                if (vm.edited) { Action("Rétablir", color = Nova.Warn) { vm.restore() }; Spacer(Modifier.width(6.dp)) }
                Action("Retour", color = Nova.Muted) { vm.back() }
            }
            if (vm.editing) LinearProgressIndicator(Modifier.fillMaxWidth().height(2.dp)) else Box(Modifier.fillMaxWidth().height(2.dp).background(Nova.Line))
            vm.editError?.let { Body(it, Modifier.fillMaxWidth().background(Nova.Offline.copy(alpha = .12f)).padding(14.dp, 10.dp), color = Nova.Offline, size = 14.sp) }
            Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp)) {
                j.legs.forEachIndexed { i, l -> LegRow(vm, l, i, now >= l.start && now < l.end) }
                Row { Strong(j.end.hm(), Modifier.width(58.dp), size = 14.sp); Body(vm.to?.name ?: j.legs.last().to.name, weight = FontWeight.SemiBold) }
                Spacer(Modifier.height(14.dp))
                Body("Horaires : ${if (j.source == Transitous.SOURCE) "Transitous (transitous.org/sources)" else j.source}", color = Nova.Muted, size = 11.sp)
            }
        }
    }
}

@Composable
private fun LegRow(vm: NovaViewModel, l: Leg, index: Int, current: Boolean) {
    var swap by remember(l) { mutableStateOf(false) }
    var stops by remember(l) { mutableStateOf(false) }
    val color = if (l.kind == LegKind.BIKE) Nova.Online else if (l.kind.street) Nova.Signal else parseColor(l.color, Nova.Muted)
    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
        Column(Modifier.width(58.dp)) {
            Strong(l.start.hm(), size = 14.sp, color = if (l.cancelled) Nova.Offline else Nova.Ink)
            if (!l.kind.street && l.delayMinutes > 0) Strong("+${l.delayMinutes} min", size = 11.sp, color = Nova.Warn) else if (l.realTime && !l.cancelled) Strong("en direct", size = 9.sp, color = Nova.Online, bold = false)
        }
        Box(Modifier.width(4.dp).fillMaxHeight().background(if (l.kind.street) color.copy(alpha = .4f) else color))
        Column(Modifier.weight(1f).padding(start = 14.dp, bottom = 18.dp)) {
            Body(l.from.name + (l.from.track?.let { " · voie $it" } ?: ""), weight = FontWeight.SemiBold, lines = 2)
            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (l.kind.street) Body("${l.kind.label} · ${formatDuration(l.duration.seconds.toDouble())}${if (l.distance > 0) " · ${formatDistance(l.distance)}" else ""}", color = Nova.Muted)
                else { LineBadge(l.line, l.color, l.textColor, l.kind); Spacer(Modifier.width(8.dp)); Body("vers ${l.headsign}", color = Nova.Muted, size = 14.sp, lines = 2) }
            }
            if (current) { Spacer(Modifier.height(4.dp)); Strong("EN COURS", color = Nova.Online, size = 11.sp) }
            if (l.cancelled) Body("Supprimé", color = Nova.Offline, weight = FontWeight.SemiBold)
            if (!l.kind.street) Body("${l.stops.size + 1} arrêt${if (l.stops.isNotEmpty()) "s" else ""} · ${formatDuration(l.duration.seconds.toDouble())}${if (l.stops.isEmpty()) "" else if (stops) " · masquer" else " · voir"}", Modifier.clickable(enabled = l.stops.isNotEmpty()) { stops = !stops }.padding(vertical = 6.dp), color = Nova.Signal, size = 13.sp)
            if (stops) l.stops.forEach { StopLine(it) }
            l.alerts.forEach { AlertBox(it) }
            if (!l.kind.street) Row(Modifier.padding(top = 2.dp)) { Body("Descendre à ${l.to.name} (${l.end.hm()})", size = 14.sp) }
            Spacer(Modifier.height(8.dp))
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (l.kind == LegKind.WALK || l.kind == LegKind.BIKE) Chip("Guider", true) { vm.guide(l) }
                Chip("Remplacer", swap) { swap = !swap }
            }
            if (swap) {
                Spacer(Modifier.height(8.dp))
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    for (k in listOf(LegKind.WALK, LegKind.BIKE, LegKind.BUS)) if (k != l.kind) Chip(k.label, false) { swap = false; vm.replace(index, k) }
                }
            }
        }
    }
}

@Composable
fun StopLine(c: StopCall) = Row(Modifier.padding(vertical = 3.dp)) {
    Strong(c.time?.hm() ?: "", Modifier.width(52.dp), size = 12.sp, color = Nova.Muted, bold = false)
    androidx.compose.material3.Text(c.name, color = if (c.cancelled) Nova.Offline else Nova.Ink, fontSize = 13.sp, fontFamily = Nova.Sans, textDecoration = if (c.cancelled) TextDecoration.LineThrough else null)
}

@Composable
fun AlertBox(a: Alert) {
    var open by remember(a) { mutableStateOf(false) }
    val color = when (a.severity) { Severity.BLOCKING -> Nova.Offline; Severity.WARNING -> Nova.Warn; Severity.INFO -> Nova.Muted }
    Column(Modifier.padding(vertical = 4.dp).fillMaxWidth().clip(Nova.Button).background(color.copy(alpha = .10f)).border(1.dp, color.copy(alpha = .4f), Nova.Button).clickable { open = !open }.padding(10.dp)) {
        Body(a.title, color = if (a.severity == Severity.INFO) Nova.Ink else color, size = 13.sp, weight = FontWeight.Medium, lines = if (open) 20 else 2)
        if (open && a.text.isNotBlank() && a.text != a.title) { Spacer(Modifier.height(4.dp)); Body(a.text, size = 13.sp) }
    }
}
