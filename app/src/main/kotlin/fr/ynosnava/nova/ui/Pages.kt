package fr.ynosnava.nova.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import fr.ynosnava.nova.BuildConfig
import fr.ynosnava.nova.core.*
import fr.ynosnava.nova.data.Prefs
import fr.ynosnava.nova.data.Settings
import fr.ynosnava.nova.data.Theme
import fr.ynosnava.nova.nav.LocationSource
import java.time.Duration
import java.time.Instant

/** Une page pleine, avec son titre et son retour. */
@Composable
private fun Page(title: String, onBack: () -> Unit, content: @Composable ColumnScope.() -> Unit) = Column(Modifier.fillMaxSize().background(Nova.Void).quietClick {}.safeDrawingPadding().padding(horizontal = 14.dp)) {
    Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) { Mono(title, Modifier.weight(1f), size = 20.sp); Action("Retour", color = Nova.Muted, onClick = onBack) }
    content()
}

@Composable
private fun Field(value: String, hint: String, modifier: Modifier = Modifier, secret: Boolean = false, onChange: (String) -> Unit) = Box(modifier.fillMaxWidth().heightIn(min = 54.dp).panel(Nova.Signal.copy(alpha = .4f)).padding(horizontal = 16.dp, vertical = 15.dp), contentAlignment = Alignment.CenterStart) {
    if (value.isEmpty()) Body(hint, color = Nova.Muted, size = 16.sp, lines = 1)
    BasicTextField(value, onChange, Modifier.fillMaxWidth(), singleLine = true, textStyle = TextStyle(color = Nova.Ink, fontSize = 16.sp, fontFamily = Nova.Sans), cursorBrush = SolidColor(Nova.Signal),
        visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None, keyboardOptions = KeyboardOptions(keyboardType = if (secret) KeyboardType.Password else KeyboardType.Text, autoCorrectEnabled = false))
}

@Composable
fun SearchScreen(vm: NovaViewModel, prefs: Prefs) = Page(when (vm.target) { Target.HOME -> "Votre maison"; Target.WORK -> "Votre travail"; Target.FROM -> "Départ"; Target.TO -> "Destination" }, { vm.back() }) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    Field(vm.query, "Adresse, lieu, gare…", Modifier.focusRequester(focus)) { vm.type(it) }
    Spacer(Modifier.height(10.dp))
    val here = LocationSource.fix.value?.at
    if (vm.query.trim().length < 2) {
        val saved = listOfNotNull(prefs.home, prefs.work).takeIf { vm.target == Target.TO || vm.target == Target.FROM }.orEmpty() + prefs.recents
        LazyColumn { items(saved) { PlaceRow(it, here) { vm.choose(it) } } }
    } else {
        Status(vm.results, "Aucun lieu trouvé.") { list -> LazyColumn { items(list) { PlaceRow(it, here) { vm.choose(it) } } } }
    }
}

@Composable
private fun PlaceRow(p: Place, here: LatLon?, onClick: () -> Unit) = Column(Modifier.fillMaxWidth().clickable(onClick = onClick)) {
    Row(Modifier.fillMaxWidth().padding(vertical = 12.dp, horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) { Body(p.name, size = 16.sp, weight = FontWeight.Medium, lines = 1); if (p.detail.isNotBlank()) Body(p.detail, color = Nova.Muted, size = 13.sp, lines = 1) }
        if (here != null) Mono(formatDistance(distance(here, p.at)), Modifier.padding(start = 10.dp), color = Nova.Muted, size = 12.sp, bold = false)
    }
    Box(Modifier.fillMaxWidth().height(1.dp).background(Nova.Line))
}

@Composable
fun AroundScreen(vm: NovaViewModel, center: LatLon?) = Page(vm.stop?.name ?: "Horaires", { if (vm.stop != null) vm.openStop(null) else { vm.pauseStops(); vm.back() } }) {
    val stop = vm.stop
    if (stop == null) {
        Field(vm.stopQuery, "Chercher un arrêt ou une gare…") { vm.typeStop(it) }
        Spacer(Modifier.height(10.dp))
        if (vm.stopQuery.isBlank()) Body("Autour de vous", color = Nova.Muted, size = 13.sp)
        Status(vm.stops, "Aucun arrêt à proximité.") { list ->
            LazyColumn { items(list) { s ->
                Column(Modifier.fillMaxWidth().clickable { vm.openStop(s) }) {
                    Row(Modifier.padding(vertical = 13.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) { Body(s.name, size = 16.sp, weight = FontWeight.Medium, lines = 1); if (s.kinds.isNotEmpty()) Body(s.kinds.sorted().joinToString(" · ") { it.label }, color = Nova.Muted, size = 13.sp, lines = 1) }
                        (LocationSource.fix.value?.at ?: center)?.let { Mono(formatDistance(distance(it, s.at)), color = Nova.Muted, size = 12.sp, bold = false) }
                    }
                    Box(Modifier.fillMaxWidth().height(1.dp).background(Nova.Line))
                }
            } }
        }
    } else {
        val now = Instant.now()
        Status(vm.departures, "Aucun passage prévu.") { list ->
            val alerts = list.flatMap { it.alerts }.distinct().sortedByDescending { it.severity }
            LazyColumn {
                items(alerts.take(4)) { AlertBox(it) }
                items(list) { d ->
                    Row(Modifier.fillMaxWidth().clickable { vm.openTrip(d) }.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        LineBadge(d.line, d.color, d.textColor, d.kind, Modifier.widthIn(max = 96.dp))
                        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) { Body(d.headsign, weight = FontWeight.Medium, lines = 1); Body((d.track?.let { "Voie $it · " } ?: "") + if (d.cancelled) "Supprimé" else if (d.realTime) "En direct" else "Horaire prévu", color = if (d.cancelled) Nova.Offline else if (d.realTime) Nova.Online else Nova.Muted, size = 12.sp) }
                        val wait = Duration.between(now, d.time).toMinutes()
                        Column(horizontalAlignment = Alignment.End) { Mono(if (d.cancelled) "–" else if (wait < 1) "à quai" else if (wait < 60) "$wait min" else d.time.hm(), color = if (d.cancelled) Nova.Offline else Nova.Ink, size = 16.sp); if (wait in 1..59) Mono(d.time.hm(), color = Nova.Muted, size = 12.sp, bold = false) }
                    }
                    Box(Modifier.fillMaxWidth().height(1.dp).background(Nova.Line))
                }
            }
        }
    }
}

@Composable
fun TripScreen(vm: NovaViewModel) = Page("Arrêts de la ligne", { vm.back() }) {
    val t = vm.trip
    Status(Load(t.value?.legs, t.error, t.busy), "Course introuvable.") { legs ->
        Column(Modifier.verticalScroll(rememberScrollState())) {
            for (l in legs.filter { !it.kind.street }) {
                Row(verticalAlignment = Alignment.CenterVertically) { LineBadge(l.line, l.color, l.textColor, l.kind); Spacer(Modifier.width(10.dp)); Body("vers ${l.headsign}", weight = FontWeight.Medium) }
                Spacer(Modifier.height(10.dp))
                l.alerts.forEach { AlertBox(it) }
                (listOf(l.from) + l.stops + l.to).forEach { StopLine(it) }
                Spacer(Modifier.height(20.dp))
            }
        }
    }
}

const val PRIM_URL = "https://prim.iledefrance-mobilites.fr"
const val SNCF_URL = "https://numerique.sncf.com/startup/api/token-developpeur/"

@Composable
fun TrafficScreen(vm: NovaViewModel, prefs: Prefs) = Page("Info trafic", { vm.back() }) {
    LaunchedEffect(Unit) { vm.loadTraffic() }
    Column(Modifier.verticalScroll(rememberScrollState())) {
        Section("RATP, RER, Transilien, tram")
        if (!prefs.hasPrim) KeyHint("La vue de toutes les lignes demande votre relais, ou une clé gratuite d'Île-de-France Mobilités.") { vm.open(Screen.SETTINGS) }
        else Status(vm.idfTraffic, "Aucune perturbation signalée.") { list -> list.forEach { Report(it) } }
        Section("SNCF : TGV, Intercités, TER")
        if (!prefs.hasSncf) KeyHint("La liste des trains perturbés demande votre relais, ou une clé gratuite de la SNCF.") { vm.open(Screen.SETTINGS) }
        else Status(vm.sncfTraffic, "Aucune perturbation signalée.") { list -> list.forEach { Report(it) } }
        Spacer(Modifier.height(16.dp))
        Body("Sans clé, les perturbations restent affichées sur vos trajets et dans les horaires de chaque arrêt.", color = Nova.Muted, size = 13.sp)
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun KeyHint(text: String, onClick: () -> Unit) = Column(Modifier.fillMaxWidth().panel().padding(14.dp)) { Body(text); Spacer(Modifier.height(10.dp)); Action("Régler", onClick = onClick) }

@Composable
private fun Report(r: LineReport) = Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
    Row(verticalAlignment = Alignment.CenterVertically) { LineBadge(r.line, r.color, r.textColor, r.kind); Spacer(Modifier.width(10.dp)); Body(r.kind.label + if (r.network.isNotBlank() && r.network != r.kind.label) " · ${r.network}" else "", color = Nova.Muted, size = 13.sp, lines = 1) }
    r.alerts.take(6).forEach { AlertBox(it) }
}

@Composable
private fun Section(title: String) { Spacer(Modifier.height(20.dp)); Mono(title, color = Nova.Signal, size = 14.sp, lines = 2); Spacer(Modifier.height(10.dp)) }

@Composable
private fun Toggle(title: String, detail: String, on: Boolean, onChange: (Boolean) -> Unit) = Row(Modifier.fillMaxWidth().clickable { onChange(!on) }.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
    Column(Modifier.weight(1f).padding(end = 12.dp)) { Body(title, weight = FontWeight.Medium); if (detail.isNotBlank()) Body(detail, color = Nova.Muted, size = 13.sp) }
    Switch(on, onChange, colors = SwitchDefaults.colors(checkedTrackColor = Nova.Signal, checkedThumbColor = Nova.Void))
}

@Composable
fun SettingsScreen(vm: NovaViewModel, prefs: Prefs) = Page("Réglages", { vm.back() }) {
    val context = LocalContext.current
    val uri = LocalUriHandler.current
    Column(Modifier.verticalScroll(rememberScrollState())) {
        Section("Lieux")
        PlaceSetting("Maison", prefs.home) { vm.searchFor(Target.HOME) }
        PlaceSetting("Travail", prefs.work) { vm.searchFor(Target.WORK) }

        Section("Carte")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Theme.entries.forEach { t -> Chip(t.label, prefs.theme == t) { Settings.update { it.copy(theme = t) } } } }

        Section("Voiture")
        Toggle("Voix", "Coupée par défaut. Elle baisse la musique le temps d'une phrase.", prefs.voice) { v -> Settings.update { it.copy(voice = v) } }
        Toggle("Éviter les péages", "", prefs.options.avoidTolls) { v -> Settings.update { it.copy(options = it.options.copy(avoidTolls = v)) } }
        Toggle("Éviter les autoroutes", "", prefs.options.avoidHighways) { v -> Settings.update { it.copy(options = it.options.copy(avoidHighways = v)) } }
        Toggle("Éviter les ferries", "", prefs.options.avoidFerries) { v -> Settings.update { it.copy(options = it.options.copy(avoidFerries = v)) } }
        Toggle("Prix des carburants", "Affichés sur la carte. Le moins cher est en vert.", prefs.showFuel) { v -> Settings.update { it.copy(showFuel = v) } }
        if (prefs.showFuel) Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) { Fuel.entries.forEach { f -> Chip(f.label, prefs.fuel == f) { Settings.update { it.copy(fuel = f) } } } }

        Section("Écran de la voiture")
        var always by remember { mutableStateOf(context.checkSelfPermission(Manifest.permission.ACCESS_BACKGROUND_LOCATION) == PackageManager.PERMISSION_GRANTED) }
        val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { always = it }
        Body(if (always) "La position fonctionne même téléphone verrouillé." else "Pour lancer un trajet depuis la voiture, téléphone verrouillé, choisissez « Toujours autoriser ».", color = Nova.Muted, size = 14.sp)
        if (!always) { Spacer(Modifier.height(10.dp)); Action("Autoriser la position") { ask.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION) } }

        Section("Relais (facultatif)")
        Body("Votre serveur garde les clés de la RATP et de la SNCF. Il alimente la page Info trafic et les trajets. Sans lui, les horaires et les alertes marchent quand même.", color = Nova.Muted, size = 14.sp)
        Spacer(Modifier.height(12.dp))
        Field(prefs.relay, "https://…/transports.php") { v -> Settings.update { it.copy(relay = v.trim()) } }
        Spacer(Modifier.height(8.dp))
        Field(prefs.relayPass, "Mot de passe du relais", secret = true) { v -> Settings.update { it.copy(relayPass = v.trim()) } }
        if (prefs.relay.isNotBlank() && !prefs.relay.startsWith("https://")) Body("L'adresse doit commencer par https://", Modifier.padding(top = 6.dp), color = Nova.Warn, size = 13.sp)
        Spacer(Modifier.height(10.dp))
        Action("Essayer le relais", enabled = prefs.hasRelay) { vm.testRelay() }
        if (vm.relayNote.isNotBlank()) Body(vm.relayNote, Modifier.padding(top = 8.dp), size = 14.sp)

        if (!prefs.hasRelay) {
        Section("Ou vos clés, sur ce téléphone")
        KeyField("Île-de-France Mobilités (RATP)", prefs.primKey, { uri.openUri(PRIM_URL) }) { k -> Settings.update { it.copy(primKey = k) } }
        KeyField("SNCF", prefs.sncfKey, { uri.openUri(SNCF_URL) }) { k -> Settings.update { it.copy(sncfKey = k) } }
        }

        Section("À propos")
        Body("Nova-Auto ${BuildConfig.VERSION_NAME}. Logiciel libre (AGPL-3.0), sans pub ni pisteur.", size = 14.sp)
        Spacer(Modifier.height(10.dp))
        val found = vm.update
        Action(if (found != null) "Télécharger ${found.first}" else "Chercher une mise à jour", filled = found != null) { if (found != null) uri.openUri(found.second) else vm.checkUpdate() }
        if (vm.updateNote.isNotBlank()) Body(vm.updateNote, Modifier.padding(top = 8.dp), color = Nova.Muted, size = 13.sp)
        Spacer(Modifier.height(6.dp))
        Body("Données : © contributeurs OpenStreetMap ; carte OpenFreeMap et OpenMapTiles ; itinéraires Valhalla (FOSSGIS) ; recherche Photon et Base Adresse Nationale ; transports Transitous, Île-de-France Mobilités et SNCF ; carburants, ministère de l'Économie ; contrôles automatiques, ministère de l'Intérieur.", color = Nova.Muted, size = 13.sp)
        Spacer(Modifier.height(10.dp))
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Chip("OpenStreetMap", false) { uri.openUri("https://www.openstreetmap.org/copyright") }
            Chip("Sources Transitous", false) { uri.openUri("https://transitous.org/sources/") }
            Chip("Code source", false) { uri.openUri("https://github.com/YnosNava/Nova-Maps") }
        }
        Spacer(Modifier.height(30.dp))
    }
}

@Composable
private fun PlaceSetting(label: String, p: Place?, onClick: () -> Unit) = Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
    Column(Modifier.weight(1f)) { Body(label, weight = FontWeight.Medium); Body(p?.detail ?: "Non défini", color = Nova.Muted, size = 13.sp, lines = 1) }
    Body(if (p == null) "Choisir" else "Modifier", color = Nova.Signal, size = 14.sp)
}

@Composable
private fun KeyField(title: String, value: String, onGet: () -> Unit, onChange: (String) -> Unit) {
    Spacer(Modifier.height(14.dp))
    Row(verticalAlignment = Alignment.CenterVertically) { Body(title, Modifier.weight(1f), weight = FontWeight.Medium); Body("Obtenir une clé", Modifier.clickable(onClick = onGet).padding(8.dp), color = Nova.Signal, size = 14.sp) }
    Field(value, "Collez votre clé", secret = true) { onChange(it.trim()) }
}
