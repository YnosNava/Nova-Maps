package fr.ynosnava.nova.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import fr.ynosnava.nova.core.distance
import fr.ynosnava.nova.data.Prefs
import fr.ynosnava.nova.core.formatDistance
import fr.ynosnava.nova.nav.LocationSource

/** Les résultats d'une recherche, numérotés sur la carte et dans la liste. */
@Composable
fun ResultsScreen(vm: NovaViewModel, prefs: Prefs, onSearchHere: () -> Unit) {
    val list = rememberLazyListState()
    val focus = LocalFocusManager.current
    LaunchedEffect(Unit) { focus.clearFocus() }
    LaunchedEffect(vm.pointed) { vm.pointed?.let { list.animateScrollToItem(it) } }
    Column(Modifier.fillMaxSize().safeDrawingPadding().padding(10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(Modifier.fillMaxWidth().panel(Nova.Signal.copy(alpha = .35f)).padding(start = 16.dp, end = 6.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).clickable { vm.back() }) { Body(vm.genre?.label ?: vm.query, size = 17.sp, weight = FontWeight.Medium, lines = 1); if (vm.genre != null) Body(if (vm.alongRoute) "Le long de votre route" else "OpenStreetMap", color = Nova.Muted, size = 12.sp, lines = 1) }
            // Un genre se referme d'un geste : la carte retrouve son calme.
            if (vm.genre != null) Action("Fermer", color = Nova.Muted) { vm.closeResults() } else Action("Liste", color = Nova.Muted) { vm.back() }
        }
        if (vm.mapMoved) { Spacer(Modifier.height(10.dp)); Action("Rechercher dans cette zone", filled = true, onClick = onSearchHere) }
        Spacer(Modifier.weight(1f))
        Column(Modifier.fillMaxWidth().fillMaxHeight(.42f).panel(Nova.LineStrong)) {
            Status(vm.found, "Rien par ici. Déplacez la carte, puis relancez la recherche.") { places ->
                val here = LocationSource.fix.value?.at
                LazyColumn(state = list) {
                    itemsIndexed(places) { i, p ->
                        val on = i == vm.pointed
                        Column(Modifier.fillMaxWidth().background(if (on) Nova.Offline.copy(alpha = .10f) else Color.Transparent).clickable { vm.pointed = i }.padding(horizontal = 14.dp, vertical = 11.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.size(28.dp).background(if (on) Nova.Offline else Nova.Fill, CircleShape), contentAlignment = Alignment.Center) { Strong("${i + 1}", color = Nova.OnFill, size = 13.sp) }
                                Column(Modifier.weight(1f).padding(horizontal = 12.dp)) { Body(p.name, size = 16.sp, weight = FontWeight.Medium, lines = 1); if (p.detail.isNotBlank()) Body(p.detail, color = Nova.Muted, size = 13.sp, lines = if (on) 3 else 1); if (p.note.isNotBlank()) Body(p.note, color = if (p.note.contains("Fermé")) Nova.Warn else Nova.Signal, size = 13.sp, lines = if (on) 3 else 1) }
                                if (here != null) Strong(formatDistance(distance(here, p.at)), color = Nova.Muted, size = 12.sp, bold = false)
                            }
                            if (on) { Spacer(Modifier.height(10.dp)); Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                val known = prefs.places.any { distance(it.at, p.at) < 5 }
                                Action(if (vm.target == Target.TO) "Y aller" else if (vm.target == Target.STOP) "Ajouter cette étape" else "Choisir", Modifier.weight(1f), filled = true) { vm.choose(p) }
                                Action(if (known) "Enregistré" else "Enregistrer", enabled = !known) { vm.edit(Draft(p.copy(note = ""))) }
                            } }
                        }
                        Box(Modifier.fillMaxWidth().height(1.dp).background(Nova.Line))
                    }
                }
            }
        }
    }
    PlaceDialog(vm)
}
