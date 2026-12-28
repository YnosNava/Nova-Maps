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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.foundation.Image
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import fr.ynosnava.nova.map.Cursor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import fr.ynosnava.nova.BuildConfig
import fr.ynosnava.nova.core.*
import fr.ynosnava.nova.data.Prefs
import fr.ynosnava.nova.data.Settings
import fr.ynosnava.nova.data.Updater
import fr.ynosnava.nova.data.Theme
import fr.ynosnava.nova.nav.LocationSource
import java.time.Duration
import java.time.Instant
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics

/** Une page pleine, avec son titre et son retour. */
@Composable
private fun Page(title: String, onBack: () -> Unit, content: @Composable ColumnScope.() -> Unit) = Column(Modifier.fillMaxSize().background(Nova.Void).quietClick {}.safeDrawingPadding().padding(horizontal = 14.dp)) {
    Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) { Strong(title, Modifier.weight(1f), size = 20.sp); Action("Retour", color = Nova.Muted, onClick = onBack) }
    content()
}

@Composable
private fun Field(value: String, hint: String, modifier: Modifier = Modifier, secret: Boolean = false, onChange: (String) -> Unit) = Box(modifier.fillMaxWidth().heightIn(min = 54.dp).panel(Nova.Signal.copy(alpha = .4f)).padding(horizontal = 16.dp, vertical = 15.dp), contentAlignment = Alignment.CenterStart) {
    if (value.isEmpty()) Body(hint, color = Nova.Muted, size = 16.sp, lines = 1)
    BasicTextField(value, onChange, Modifier.fillMaxWidth(), singleLine = true, textStyle = TextStyle(color = Nova.Ink, fontSize = 16.sp, fontFamily = Nova.Sans), cursorBrush = SolidColor(Nova.Signal),
        visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None, keyboardOptions = KeyboardOptions(keyboardType = if (secret) KeyboardType.Password else KeyboardType.Text, autoCorrectEnabled = false))
}

@Composable
fun SearchScreen(vm: NovaViewModel, prefs: Prefs) = Page(when (vm.target) { Target.FROM -> "Départ"; Target.TO -> "Destination"; Target.STOP -> "Étape" }, { vm.back() }) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    Field(vm.query, "Adresse, lieu, gare…", Modifier.focusRequester(focus)) { vm.type(it) }
    Spacer(Modifier.height(10.dp))
    val here = LocationSource.fix.value?.at
    if (vm.query.trim().length < 2) {
        val saved = prefs.places + prefs.recents.filter { it !in prefs.places }
        // Deux rangées qui glissent : les genres sont là, sans chasser vos lieux.
        Column(Modifier.horizontalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            for (row in Genre.entries.withIndex().groupBy { it.index % 2 }.values) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { for ((_, g) in row) Chip(g.label, false) { vm.explore(g) } }
        }
        Spacer(Modifier.height(6.dp))
        LazyColumn { items(saved) { PlaceRow(it, here) { vm.choose(it) } } }
    } else {
        Genre.of(vm.query)?.let { g -> Action(g.label + if (vm.target == Target.STOP) " sur la route" else " autour de vous", Modifier.fillMaxWidth(), filled = true) { vm.explore(g) }; Spacer(Modifier.height(6.dp)) }
        if (!vm.results.value.isNullOrEmpty()) { Action("Voir sur la carte", Modifier.fillMaxWidth()) { vm.showOnMap() }; Spacer(Modifier.height(6.dp)) }
        Status(vm.results, "Aucun lieu trouvé.") { list -> LazyColumn { items(list) { PlaceRow(it, here) { vm.choose(it) } } } }
    }
}

/** Vos lieux, sous vos propres noms. Toucher un lieu y mène. */
@Composable
fun PlacesScreen(vm: NovaViewModel, prefs: Prefs) = Page("Vos lieux", { vm.back() }) {
    val here = LocationSource.fix.value?.at
    Action("Ajouter un lieu", Modifier.fillMaxWidth(), filled = true) { vm.edit(Draft()) }
    Spacer(Modifier.height(10.dp))
    if (prefs.places.isEmpty()) Body("Enregistrez ici votre maison, votre travail, la famille, une salle… sous le nom que vous voulez.", color = Nova.Muted)
    LazyColumn { itemsIndexed(prefs.places) { i, p ->
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Row(Modifier.weight(1f).clickable { vm.go(p) }.padding(vertical = 12.dp, horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) { Body(p.name, size = 16.sp, weight = FontWeight.Medium, lines = 1); if (p.detail.isNotBlank()) Body(p.detail, color = Nova.Muted, size = 13.sp, lines = 1) }
                    if (here != null) Strong(formatDistance(distance(here, p.at)), Modifier.padding(start = 10.dp), color = Nova.Muted, size = 12.sp, bold = false)
                }
                Body("Modifier", Modifier.clickable { vm.edit(Draft(p, i)) }.padding(horizontal = 10.dp, vertical = 16.dp).semantics { contentDescription = "Modifier ${p.name}" }, color = Nova.Signal, size = 14.sp)
            }
            Box(Modifier.fillMaxWidth().height(1.dp).background(Nova.Line))
        }
    } }
    PlaceDialog(vm)
}

/** Un nom, une adresse. Un lieu pris sur la carte ne demande que son nom : on sait déjà où il est. */
@Composable
fun PlaceDialog(vm: NovaViewModel) {
    val d = vm.draft ?: return
    androidx.compose.ui.window.Dialog({ vm.edit(null) }) {
        var name by remember(d) { mutableStateOf(d.place?.name.orEmpty().take(40)) }
        var address by remember(d) { mutableStateOf(d.place?.detail.orEmpty()) }
        val onMap = d.place != null && d.index < 0
        val load = vm.located
        Column(Modifier.panel(Nova.LineStrong).verticalScroll(rememberScrollState()).padding(18.dp)) {
            Strong(if (d.index < 0) "Nouveau lieu" else "Modifier le lieu", size = 17.sp)
            Spacer(Modifier.height(12.dp))
            Body("Nom", color = Nova.Muted, size = 13.sp)
            Spacer(Modifier.height(6.dp))
            Field(name, "Maison, Travail, Chez Paul…") { name = it.take(40) }
            Spacer(Modifier.height(12.dp))
            if (onMap) Body(d.place!!.address, color = Nova.Muted, size = 13.sp, lines = 2)
            else {
                Body("Adresse", color = Nova.Muted, size = 13.sp)
                Spacer(Modifier.height(6.dp))
                Field(address, "12 rue de la Gare, 94110 Arcueil") { address = it.take(160); vm.retype() }
            }
            load.error?.let { Spacer(Modifier.height(10.dp)); Body(it, color = Nova.Offline, size = 13.sp) }
            load.value?.let {
                Spacer(Modifier.height(10.dp))
                Body("Est-ce bien ici ?", color = Nova.Warn, size = 13.sp)
                Body(it.place.address, size = 15.sp, weight = FontWeight.Medium, lines = 3)
                Body("Sinon, précisez l'adresse.", color = Nova.Muted, size = 13.sp)
            }
            Spacer(Modifier.height(14.dp))
            Action(if (load.busy) "Vérification…" else if (load.value != null) "Oui, enregistrer" else "Enregistrer", Modifier.fillMaxWidth(), filled = true, enabled = !load.busy && name.isNotBlank() && (onMap || address.trim().length >= 3 || address == d.place?.detail)) { vm.savePlace(name, address) }
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Action("Annuler", Modifier.weight(1f), color = Nova.Muted) { vm.edit(null) }
                if (d.index >= 0) Action("Supprimer", Modifier.weight(1f), color = Nova.Offline) { vm.removePlace(d.index) }
            }
        }
    }
}

@Composable
private fun PlaceRow(p: Place, here: LatLon?, onClick: () -> Unit) = Column(Modifier.fillMaxWidth().clickable(onClick = onClick)) {
    Row(Modifier.fillMaxWidth().padding(vertical = 12.dp, horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) { Body(p.name, size = 16.sp, weight = FontWeight.Medium, lines = 1); if (p.detail.isNotBlank()) Body(p.detail, color = Nova.Muted, size = 13.sp, lines = 1) }
        if (here != null) Strong(formatDistance(distance(here, p.at)), Modifier.padding(start = 10.dp), color = Nova.Muted, size = 12.sp, bold = false)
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
        Status(vm.nearby, "Aucun arrêt à proximité.") { list ->
            LazyColumn { items(list) { s ->
                Column(Modifier.fillMaxWidth().clickable { vm.openStop(s) }) {
                    Row(Modifier.padding(vertical = 13.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) { Body(s.name, size = 16.sp, weight = FontWeight.Medium, lines = 1); if (s.kinds.isNotEmpty()) Body(s.kinds.sorted().joinToString(" · ") { it.label }, color = Nova.Muted, size = 13.sp, lines = 1) }
                        (LocationSource.fix.value?.at ?: center)?.let { Strong(formatDistance(distance(it, s.at)), color = Nova.Muted, size = 12.sp, bold = false) }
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
                        Column(horizontalAlignment = Alignment.End) { Strong(if (d.cancelled) "–" else if (wait < 1) "à quai" else if (wait < 60) "$wait min" else d.time.hm(), color = if (d.cancelled) Nova.Offline else Nova.Ink, size = 16.sp); if (wait in 1..59) Strong(d.time.hm(), color = Nova.Muted, size = 12.sp, bold = false) }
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
        if (!prefs.hasPrim) KeyHint("La vue de toutes les lignes demande votre relais, ou une clé gratuite d'Île-de-France Mobilités.") { vm.settings(Tab.SOURCES) }
        else Status(vm.idfTraffic, "Aucune perturbation signalée.") { list -> list.forEach { Report(it) } }
        Section("SNCF : TGV, Intercités, TER")
        if (!prefs.hasSncf) KeyHint("La liste des trains perturbés demande votre relais, ou une clé gratuite de la SNCF.") { vm.settings(Tab.SOURCES) }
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
private fun Section(title: String) { Spacer(Modifier.height(20.dp)); Strong(title, color = Nova.Signal, size = 14.sp, lines = 2); Spacer(Modifier.height(10.dp)) }

@Composable
private fun Toggle(title: String, detail: String, on: Boolean, onChange: (Boolean) -> Unit) = Row(Modifier.fillMaxWidth().clickable { onChange(!on) }.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
    Column(Modifier.weight(1f).padding(end = 12.dp)) { Body(title, weight = FontWeight.Medium); if (detail.isNotBlank()) Body(detail, color = Nova.Muted, size = 13.sp) }
    Switch(on, onChange, colors = SwitchDefaults.colors(checkedTrackColor = Nova.Fill, checkedThumbColor = Nova.OnFill, uncheckedTrackColor = Nova.Raised, uncheckedThumbColor = Nova.Muted, uncheckedBorderColor = Nova.LineStrong))
}

@Composable
fun SettingsScreen(vm: NovaViewModel, prefs: Prefs) = Page("Réglages", { vm.back() }) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        // Chaque onglet à la mesure de son nom : cinq tiennent sur un téléphone étroit.
        for (t in Tab.entries) Box(
            Modifier.weight(t.label.length + 2.5f).heightIn(min = 44.dp).clip(Nova.Button).background(if (t == vm.tab) Nova.Fill else Nova.Raised).clickable { vm.tab = t }, contentAlignment = Alignment.Center,
        ) { Body(t.label, color = if (t == vm.tab) Nova.OnFill else Nova.Ink, size = 12.sp, weight = FontWeight.SemiBold, lines = 1) }
    }
    androidx.compose.runtime.key(vm.tab) {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            when (vm.tab) { Tab.GENERAL -> GeneralTab(vm, prefs); Tab.LOOK -> LookTab(prefs); Tab.CAR -> CarTab(prefs); Tab.TRANSIT -> TransitTab(prefs); Tab.SOURCES -> SourcesTab(vm, prefs) }
            Spacer(Modifier.height(30.dp))
        }
    }
}

@Composable
private fun <T> Choice(title: String, detail: String, options: List<Pair<T, String>>, value: T, onChange: (T) -> Unit) {
    Spacer(Modifier.height(14.dp))
    Body(title, weight = FontWeight.Medium)
    if (detail.isNotBlank()) Body(detail, color = Nova.Muted, size = 13.sp)
    Spacer(Modifier.height(8.dp))
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) { for ((v, label) in options) Chip(label, v == value) { onChange(v) } }
}

/** Tout se passe ici : chercher, télécharger, installer. */
@Composable
private fun UpdateBlock() {
    val state by Updater.state.collectAsStateWithLifecycle()
    fun mo(b: Long) = String.format(java.util.Locale.FRANCE, "%.0f Mo", b / 1e6)
    @Composable fun title(r: Release) { Body("Nova-Maps ${r.tag.removePrefix("v")}", size = 17.sp, weight = FontWeight.SemiBold); Spacer(Modifier.height(8.dp)) }
    when (val s = state) {
        Updater.State.Idle -> Action("Chercher une mise à jour") { Updater.check() }
        Updater.State.Checking -> Action("Recherche…", enabled = false) {}
        Updater.State.Latest -> { Action("Chercher une mise à jour") { Updater.check() }; Body("Vous avez la dernière version.", Modifier.padding(top = 8.dp), color = Nova.Online, size = 13.sp) }
        is Updater.State.Available -> {
            title(s.release)
            Action("Installer (${mo(s.release.size)})", Modifier.fillMaxWidth(), filled = true) { Updater.download(s.release) }
            if (s.release.notes.isNotBlank()) { Spacer(Modifier.height(12.dp)); Body(s.release.notes, color = Nova.Muted, size = 13.sp) }
        }
        is Updater.State.Downloading -> {
            title(s.release)
            Body("Téléchargement : ${(s.progress * 100).toInt()} %", color = Nova.Muted, size = 13.sp)
            Spacer(Modifier.height(8.dp))
            Box(Modifier.fillMaxWidth().height(8.dp).clip(Nova.Button).background(Nova.Raised)) { Box(Modifier.fillMaxWidth(s.progress).fillMaxHeight().background(Nova.Fill)) }
        }
        is Updater.State.Ready -> { title(s.release); Action("Installer", Modifier.fillMaxWidth(), filled = true) { Updater.install() }; if (s.note.isNotBlank()) Body(s.note, Modifier.padding(top = 8.dp), color = Nova.Warn, size = 13.sp) }
        is Updater.State.Installing -> { title(s.release); Body("Installation… L'application va se fermer : rouvrez-la ensuite.", color = Nova.Muted, size = 13.sp) }
        is Updater.State.Failed -> { s.release?.let { title(it) }; Action("Réessayer") { s.release?.let(Updater::download) ?: Updater.check() }; Body(s.message, Modifier.padding(top = 8.dp), color = Nova.Offline, size = 13.sp) }
    }
}

@Composable
private fun GeneralTab(vm: NovaViewModel, prefs: Prefs) {
        val uri = LocalUriHandler.current
        // Une nouvelle version passe devant tout le reste.
        val news by Updater.state.collectAsStateWithLifecycle()
        val fresh = news !is Updater.State.Idle && news !is Updater.State.Latest && news !is Updater.State.Checking
        if (fresh) { Section("Mise à jour"); UpdateBlock() }
        Section("Lieux")
        Row(Modifier.fillMaxWidth().clickable { vm.open(Screen.PLACES) }.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) { Body("Vos lieux", weight = FontWeight.Medium); Body(prefs.places.joinToString(", ") { it.name }.ifBlank { "Aucun pour l'instant" }, color = Nova.Muted, size = 13.sp, lines = 1) }
            Body("Ouvrir", color = Nova.Signal, size = 14.sp)
        }

        Section("Trajets")
        Choice("Mode ouvert en premier", "", TravelMode.entries.map { it to it.label }, prefs.mode) { v -> Settings.update { it.copy(mode = v) } }
        Choice("Votre allure à pied", "", listOf(4.0 to "Tranquille", 5.0 to "Normale", 6.0 to "Rapide"), prefs.options.pace.walk) { v -> Settings.update { it.copy(options = it.options.copy(pace = it.options.pace.copy(walk = v))) } }
        Choice("Votre allure à vélo", "", listOf(14.0 to "Tranquille", 18.0 to "Normale", 23.0 to "Rapide"), prefs.options.pace.bike) { v -> Settings.update { it.copy(options = it.options.copy(pace = it.options.pace.copy(bike = v))) } }

        Section("À propos")
        Body("Nova-Maps ${BuildConfig.VERSION_NAME}. Logiciel libre (AGPL-3.0), sans pub ni pisteur.", size = 14.sp)
        Spacer(Modifier.height(10.dp))
        if (!fresh) UpdateBlock()
        Toggle("Chercher à l'ouverture", "Demande à GitHub s'il existe une version plus récente, au plus deux fois par jour. Rien ne s'installe sans vous.", prefs.autoUpdate) { v -> Settings.update { it.copy(autoUpdate = v) } }
        Spacer(Modifier.height(10.dp))
        Body("Données : © contributeurs OpenStreetMap ; carte OpenFreeMap et OpenMapTiles ; photos aériennes IGN ; tracé des lignes Île-de-France Mobilités ; itinéraires Valhalla (FOSSGIS) ; recherche Photon et Base Adresse Nationale ; transports Transitous, Île-de-France Mobilités et SNCF ; carburants, ministère de l'Économie ; bornes, Point d'Accès National et Qualicharge ; contrôles automatiques, ministère de l'Intérieur ; trafic habituel, comptages de la Ville de Paris (ODbL) et indice TomTom 2025.", color = Nova.Muted, size = 13.sp)
        Spacer(Modifier.height(10.dp))
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Chip("OpenStreetMap", false) { uri.openUri("https://www.openstreetmap.org/copyright") }
            Chip("Sources Transitous", false) { uri.openUri("https://transitous.org/sources/") }
            Chip("Code source", false) { uri.openUri("https://github.com/YnosNava/Nova-Maps") }
        }
}

@Composable
private fun CarTab(prefs: Prefs) {
        val context = LocalContext.current
        Spacer(Modifier.height(10.dp))
        Toggle("Voix", "Coupée par défaut. Elle baisse la musique le temps d'une phrase.", prefs.voice) { v -> Settings.update { it.copy(voice = v) } }
        Toggle("Éviter les péages", "", prefs.options.avoidTolls) { v -> Settings.update { it.copy(options = it.options.copy(avoidTolls = v)) } }
        Toggle("Éviter les autoroutes", "", prefs.options.avoidHighways) { v -> Settings.update { it.copy(options = it.options.copy(avoidHighways = v)) } }
        Toggle("Éviter les ferries", "", prefs.options.avoidFerries) { v -> Settings.update { it.copy(options = it.options.copy(avoidFerries = v)) } }
        Toggle("Carburants et bornes", "Cochez-en plusieurs : chaque station montre le premier carburant qu'elle vend, GPL en tête. Le trait épais désigne le moins cher à l'écran.", prefs.showFuel) { v -> Settings.update { it.copy(showFuel = v) } }
        if (prefs.showFuel) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { Fuel.entries.forEach { f -> Chip(f.label, f in prefs.fuels) { Settings.update { it.copy(fuels = if (f in it.fuels) it.fuels - f else it.fuels + f) } } }; Chip("Électrique", prefs.charge) { Settings.update { it.copy(charge = !it.charge) } } }
        if (prefs.showFuel && prefs.charge) {
            Spacer(Modifier.height(12.dp)); Body("Puissance des bornes", weight = FontWeight.Medium)
            Body("La carte montre leur prix au kWh, sans abonnement. Un point violet : l'exploitant ne le publie pas. Touchez une borne pour sa puissance et ses prises. De loin, seules les plus rapides s'affichent.", color = Nova.Muted, size = 13.sp)
            Spacer(Modifier.height(8.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { Chargers.LEVELS.forEach { k -> Chip(if (k == 0) "Toutes" else "$k kW et +", prefs.chargeMin == k) { Settings.update { it.copy(chargeMin = k) } } } }
        }
        if (prefs.showFuel && (prefs.fuels.isNotEmpty() || prefs.charge)) PriceRanges(prefs)

        Section("Écran de la voiture")
        Body("Zoom de la carte", weight = FontWeight.Medium)
        Body(if (prefs.carZoom == null) "Il suit votre vitesse. Les boutons + et − de l'écran le fixent." else "Fixé par les boutons + et − de l'écran.", color = Nova.Muted, size = 13.sp)
        if (prefs.carZoom != null) { Spacer(Modifier.height(8.dp)); Action("Revenir au zoom automatique") { Settings.update { it.copy(carZoom = null) } } }
        Spacer(Modifier.height(16.dp))
        var always by remember { mutableStateOf(context.checkSelfPermission(Manifest.permission.ACCESS_BACKGROUND_LOCATION) == PackageManager.PERMISSION_GRANTED) }
        val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { always = it }
        Body(if (always) "La position fonctionne même téléphone verrouillé." else "Pour lancer un trajet depuis la voiture, téléphone verrouillé, choisissez « Toujours autoriser ».", color = Nova.Muted, size = 14.sp)
        if (!always) { Spacer(Modifier.height(10.dp)); Action("Autoriser la position") { ask.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION) } }
}

@Composable
private fun LookTab(prefs: Prefs) {
        Section("Couleurs")
        for (two in Look.entries.chunked(2)) Row(Modifier.padding(bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) { two.forEach { l -> LookCard(prefs.copy(look = l), prefs.look == l, Modifier.weight(1f)) { Settings.update { it.copy(look = l) } } } }
        Spacer(Modifier.height(2.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Theme.entries.forEach { t -> Chip(t.label, prefs.theme == t) { Settings.update { it.copy(theme = t) } } } }
        Body(if (prefs.look == Look.NOVA) "En clair, Nova éclaircit la carte et garde ses panneaux sombres. Auto suit le téléphone, ou la voiture." else "Auto suit le téléphone, ou la voiture.", Modifier.padding(top = 8.dp), color = Nova.Muted, size = 13.sp)

        if (prefs.look == Look.CUSTOM) {
            fun mine(change: (CustomColors) -> CustomColors) = Settings.update { it.copy(custom = change(it.custom)) }
            Spacer(Modifier.height(8.dp))
            ColorSetting("Fond en clair", prefs.custom.light) { c -> mine { it.copy(light = c) } }
            ColorSetting("Fond en sombre", prefs.custom.dark) { c -> mine { it.copy(dark = c) } }
            ColorSetting("Accent", prefs.custom.accent) { c -> mine { it.copy(accent = c) } }
            Body("L'appli déduit les panneaux, les textes et la carte de ces trois couleurs, et les ajuste pour qu'ils restent lisibles.", Modifier.padding(top = 6.dp), color = Nova.Muted, size = 13.sp)
            if (prefs.custom != CustomColors()) { Spacer(Modifier.height(10.dp)); Action("Couleurs de départ", color = Nova.Muted) { mine { CustomColors() } } }
        }

        Section("Flèche")
        val context = LocalContext.current
        val scope = rememberCoroutineScope()
        var note by remember { mutableStateOf("") }
        val pick = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
            if (uri != null) scope.launch {
                note = "Import…"
                runCatching { withContext(Dispatchers.IO) { Cursor.import(context, uri) } }
                    .onSuccess { v -> note = ""; Settings.update { it.copy(arrowImage = v) } }
                    .onFailure { note = (it as? IllegalArgumentException)?.message ?: "Image illisible. Essayez un PNG, un JPEG ou un WebP." }
            }
        }
        val own = prefs.arrowImage > 0
        Row(verticalAlignment = Alignment.CenterVertically) {
            val px = with(LocalDensity.current) { 58.dp.roundToPx() }
            val b = remember(prefs.arrowColor, prefs.arrowImage, Nova.skin) { Cursor(prefs).arrow(context, px).asImageBitmap() }
            // Sur un vrai bout de carte : c'est là qu'elle doit se voir.
            Box(Modifier.size(84.dp).clip(Nova.Card).background(Color(android.graphics.Color.parseColor(Nova.skin.map.land))).border(1.dp, Nova.LineStrong, Nova.Card), contentAlignment = Alignment.Center) {
                Box(Modifier.width(12.dp).fillMaxHeight().background(Color(Nova.skin.route)))
                Image(b, "Votre flèche", Modifier.size(58.dp))
            }
            Spacer(Modifier.width(14.dp))
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Action(if (own) "Changer l'image" else "Importer une image") { note = ""; runCatching { pick.launch("image/*") }.onFailure { note = "Aucune appli pour choisir une image." } }
                if (own) Action("Revenir à la flèche", color = Nova.Muted) { Settings.update { it.copy(arrowImage = 0) }; Cursor.forget(context) }
            }
        }
        if (note.isNotBlank()) Body(note, Modifier.padding(top = 8.dp), color = Nova.Warn, size = 13.sp)
        Body(if (own) "Elle remplace la flèche pendant les trajets, sur le téléphone et dans la voiture." else "Le haut de l'image sera l'avant. Elle est réduite sans être déformée, et sa transparence est gardée.", Modifier.padding(top = 8.dp), color = Nova.Muted, size = 13.sp)
        if (own) Toggle("Tourner avec la route", "Coupé, l'image reste droite à l'écran.", prefs.arrowTurns) { v -> Settings.update { it.copy(arrowTurns = v) } }

        Spacer(Modifier.height(16.dp))
        Body(if (own) "Couleur du point, hors trajet" else "Couleur", weight = FontWeight.Medium)
        Spacer(Modifier.height(8.dp))
        fun paint(c: Int?) = Settings.update { it.copy(arrowColor = c) }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Chip("Celle du thème", prefs.arrowColor == null) { paint(null) }
            for ((name, c) in ARROWS) Box(Modifier.size(40.dp).clip(CircleShape).background(Color(c)).border(if (prefs.arrowColor == c) 3.dp else 1.dp, if (prefs.arrowColor == c) Nova.Ink else Nova.LineStrong, CircleShape)
                .clickable { paint(c) }.semantics { contentDescription = name; selected = prefs.arrowColor == c })
        }
        ColorSetting("Autre couleur", prefs.arrowColor ?: Nova.skin.route) { paint(it) }
}

/** Une couleur : sa pastille, son code, et trois réglettes une fois ouverte. */
@Composable
private fun ColorSetting(title: String, value: Int, onChange: (Int) -> Unit) {
    var open by rememberSaveable(title) { mutableStateOf(false) }
    val hsl = remember { FloatArray(3) }
    var hue by remember { mutableFloatStateOf(0f) }
    var vivid by remember { mutableFloatStateOf(0f) }
    var tone by remember { mutableFloatStateOf(0f) }
    fun mix() = androidx.core.graphics.ColorUtils.HSLToColor(floatArrayOf(hue, vivid, tone))
    // Relire la valeur seulement si elle vient d'ailleurs : un gris perdrait sinon sa teinte sous le doigt.
    var mine by remember { mutableStateOf<Int?>(null) }
    if (mine != value) { androidx.core.graphics.ColorUtils.colorToHSL(value, hsl); if (hsl[1] > .01f) hue = hsl[0]; vivid = hsl[1]; tone = hsl[2]; mine = value }
    fun send(c: Int) { mine = c; onChange(c) }
    Row(Modifier.fillMaxWidth().clickable { open = !open }.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(36.dp).clip(CircleShape).background(Color(if (open) mix() else value)).border(1.dp, Nova.LineStrong, CircleShape))
        Body(title, Modifier.weight(1f).padding(start = 12.dp), weight = FontWeight.Medium)
        Body(if (open) "Fermer" else "Modifier", color = Nova.Signal, size = 14.sp)
    }
    if (!open) return
    val paint = SliderDefaults.colors(thumbColor = Nova.Signal, activeTrackColor = Nova.Signal, inactiveTrackColor = Nova.Raised)
    for ((name, get, set) in listOf(Triple("Teinte", hue / 359f) { v: Float -> hue = v * 359f }, Triple("Vivacité", vivid) { v: Float -> vivid = v }, Triple("Clarté", tone) { v: Float -> tone = v })) {
        Body(name, color = Nova.Muted, size = 13.sp)
        Slider(get, set, Modifier.semantics { contentDescription = "$title, $name" }, onValueChangeFinished = { send(mix()) }, colors = paint)
    }
    val code = "#%06X".format(value and 0xFFFFFF)
    var typed by remember(code) { mutableStateOf(code) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Body("Code", color = Nova.Muted, size = 13.sp); Spacer(Modifier.width(10.dp))
        BasicTextField(typed, { t ->
            typed = t.take(7)
            Regex("#?([0-9a-fA-F]{6})").matchEntire(typed.trim())?.let { onChange(it.groupValues[1].toInt(16) or 0xFF000000.toInt()) }
        }, Modifier.width(130.dp).clip(Nova.Button).background(Nova.Panel).border(1.dp, Nova.LineStrong, Nova.Button).padding(horizontal = 12.dp, vertical = 12.dp).semantics { contentDescription = "$title, code" },
            singleLine = true, textStyle = TextStyle(color = Nova.Ink, fontSize = 15.sp, fontFamily = Nova.Sans), cursorBrush = SolidColor(Nova.Signal))
    }
    Spacer(Modifier.height(10.dp))
}

private val ARROWS = listOf("Cyan" to 0xFF22D3EE, "Vert clair" to 0xFFCFF049, "Vert" to 0xFF35B56A, "Bleu" to 0xFF3B82F6, "Violet" to 0xFF9B6BF2, "Rose" to 0xFFF062A8, "Rouge" to 0xFFE5484D, "Orange" to 0xFFF59E42, "Jaune" to 0xFFFFD43B, "Blanc" to 0xFFFFFFFF, "Noir" to 0xFF1C2020).map { (n, c) -> n to c.toInt() }

/** Un thème, montré à ses propres couleurs : un bout de carte et un bouton. */
@Composable
private fun LookCard(prefs: Prefs, on: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val k = prefs.skin(Nova.skin.night)
    fun c(v: Int) = Color(v)
    fun c(s: String) = Color(android.graphics.Color.parseColor(s))
    Column(modifier.clip(Nova.Card).background(c(k.panel)).border(if (on) 2.dp else 1.dp, if (on) Nova.Signal else Nova.LineStrong, Nova.Card).clickable(onClick = onClick).semantics { selected = on; role = androidx.compose.ui.semantics.Role.RadioButton }) {
        androidx.compose.foundation.Canvas(Modifier.fillMaxWidth().height(58.dp)) {
            val u = size.height / 58f; val w = size.width
            fun at(x: Float, y: Float) = androidx.compose.ui.geometry.Offset(w * x, y * u)
            fun road(color: Color, a: androidx.compose.ui.geometry.Offset, b: androidx.compose.ui.geometry.Offset, t: Float) = drawLine(color, a, b, t * u, androidx.compose.ui.graphics.StrokeCap.Round)
            drawRect(c(k.map.land)); drawCircle(c(k.map.park), 24f * u, at(.12f, 6f)); drawCircle(c(k.map.water), 22f * u, at(1f, 58f))
            road(c(k.map.primary), at(0f, 46f), at(1f, 26f), 5f); road(c(k.map.motorwayRoad), at(.62f, -4f), at(.8f, 62f), 6f)
            road(c(k.routeCasing), at(.3f, 58f), at(.42f, 8f), 8f); road(c(k.route), at(.3f, 58f), at(.42f, 8f), 5f)
        }
        Row(Modifier.padding(horizontal = 9.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
            Body(prefs.look.label, Modifier.weight(1f), color = c(k.ink), size = 13.sp, weight = FontWeight.SemiBold, lines = 1)
            Box(Modifier.size(14.dp).clip(Nova.Button).background(c(k.fill)))
        }
    }
}

/** Les seuils de couleur, en euros le litre ou le kWh, pour chaque énergie cochée. */
@Composable
private fun PriceRanges(prefs: Prefs) {
    Spacer(Modifier.height(18.dp))
    Body("Couleur des prix", weight = FontWeight.Medium)
    Body("Vert en dessous du premier seuil, rouge à partir du second, jaune entre les deux. En euros le litre, ou le kWh.", color = Nova.Muted, size = 13.sp)
    // null : l'électricité.
    for (f in Fuel.entries.filter { it in prefs.fuels } + if (prefs.charge) listOf(null) else emptyList()) androidx.compose.runtime.key(f) {
        val r = if (f == null) prefs.chargeRange else prefs.range(f)
        fun save(n: PriceRange) = Settings.update { if (f == null) it.copy(chargeRange = n) else it.copy(ranges = if (n == f.range) it.ranges - f else it.ranges + (f to n)) }
        Spacer(Modifier.height(12.dp))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Body(f?.label ?: "Électrique", Modifier.weight(1f), lines = 1)
            PriceField("Vert sous", r.green, Nova.Online) { save(r.copy(green = it)) }
            PriceField("Rouge dès", r.red, Nova.Offline) { save(r.copy(red = it)) }
        }
        if (r.green > r.red) Body("Le seuil rouge doit dépasser le vert.", Modifier.padding(top = 4.dp), color = Nova.Warn, size = 13.sp)
    }
    if (prefs.ranges.isNotEmpty() || prefs.chargeRange != Chargers.RANGE) { Spacer(Modifier.height(12.dp)); Action("Valeurs par défaut", color = Nova.Muted) { Settings.update { it.copy(ranges = emptyMap(), chargeRange = Chargers.RANGE) } } }
}

@Composable
private fun PriceField(title: String, value: Double, color: androidx.compose.ui.graphics.Color, onChange: (Double) -> Unit) {
    fun show(v: Double) = String.format(java.util.Locale.FRANCE, "%.3f", v).removeSuffix("0")
    var text by remember { mutableStateOf(show(value)) }
    // « Valeurs par défaut » change le nombre d'ailleurs que du clavier : le champ suit.
    LaunchedEffect(value) { if (Fuel.parsePrice(text) != value) text = show(value) }
    val valid = Fuel.parsePrice(text) != null
    Column(Modifier.width(112.dp)) {
        Body(title, color = color, size = 12.sp)
        Spacer(Modifier.height(4.dp))
        Box(Modifier.fillMaxWidth().height(48.dp).clip(Nova.Button).background(Nova.Panel).border(1.dp, if (valid) color.copy(alpha = .6f) else Nova.Warn, Nova.Button).padding(horizontal = 12.dp), contentAlignment = Alignment.CenterStart) {
            BasicTextField(text, { text = it.take(6); Fuel.parsePrice(it)?.let(onChange) }, Modifier.fillMaxWidth(), singleLine = true, textStyle = TextStyle(color = Nova.Ink, fontSize = 16.sp, fontFamily = Nova.Sans), cursorBrush = SolidColor(Nova.Signal), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
        }
    }
}

@Composable
private fun TransitTab(prefs: Prefs) {
    val rules = prefs.swaps
    fun change(f: (SwapRules) -> SwapRules) = Settings.update { it.copy(swaps = f(it.swaps)) }
    Section("Remplacements automatiques")
    Body("Appliqués à chaque recherche. « Rétablir » vous rend toujours le trajet d'origine.", color = Nova.Muted, size = 14.sp)
    for ((kind, title) in listOf(LegKind.BUS to "Le bus", LegKind.TRAM to "Le tram", LegKind.METRO to "Le métro"))
        Choice<LegKind?>(title, "", listOf(null to "Garder", LegKind.BIKE to "Par le vélo", LegKind.WALK to "Par la marche"), rules.swaps[kind]) { v -> change { r -> r.copy(swaps = if (v == null) r.swaps - kind else r.swaps + (kind to v)) } }
    Choice("Les longues marches, par le vélo", "", listOf(0 to "Jamais", 10 to "Dès 10 min", 15 to "Dès 15 min", 20 to "Dès 20 min"), rules.longWalk) { v -> change { it.copy(longWalk = v) } }
    Choice("Durée maximale d'une étape remplacée", "Au-delà, le trajet garde son transport.", listOf(10 to "10 min", 20 to "20 min", 30 to "30 min", 45 to "45 min", 60 to "1 h"), rules.limit) { v -> change { it.copy(limit = v) } }
    Spacer(Modifier.height(14.dp))
    Body("L'appli ne sait pas si un vélo vous attend sur place, ni si le vôtre est admis à bord du train.", color = Nova.Muted, size = 13.sp)
}

@Composable
private fun SourcesTab(vm: NovaViewModel, prefs: Prefs) {
        val uri = LocalUriHandler.current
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
}

@Composable
private fun KeyField(title: String, value: String, onGet: () -> Unit, onChange: (String) -> Unit) {
    Spacer(Modifier.height(14.dp))
    Row(verticalAlignment = Alignment.CenterVertically) { Body(title, Modifier.weight(1f), weight = FontWeight.Medium); Body("Obtenir une clé", Modifier.clickable(onClick = onGet).padding(8.dp), color = Nova.Signal, size = 14.sp) }
    Field(value, "Collez votre clé", secret = true) { onChange(it.trim()) }
}
