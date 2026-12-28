package fr.ynosnava.nova.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import fr.ynosnava.nova.core.Share
import fr.ynosnava.nova.core.formatDuration
import fr.ynosnava.nova.data.Repository
import fr.ynosnava.nova.map.Cursor
import fr.ynosnava.nova.nav.ShareService
import fr.ynosnava.nova.nav.ShareSession
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

private const val DAY_MS = 86_400_000L
/** Le serveur ne garde rien au-delà d'un mois. */
private const val LONGEST = 31 * DAY_MS
private val RHYTHMS = listOf(15 to "15 s", 60 to "1 min", 300 to "5 min", 900 to "15 min", 1800 to "30 min", 3600 to "1 h")

/** Ce que montre le panneau ; gardé d'une ouverture à l'autre. */
object ShareForm { var advanced by mutableStateOf(false); var until by mutableStateOf(false) }

/** Discret, de la taille du bouton « Calques » ; rouge tant que la position est partagée. */
@Composable
fun ShareButton(onClick: () -> Unit) {
    val share by ShareSession.state.collectAsStateWithLifecycle()
    val on = share != null
    val ink = if (on) Color.White else Nova.Signal
    Box(
        Modifier.size(48.dp).clip(Nova.Button).background(if (on) Color(0xFFD92D45) else Nova.Raised).border(1.dp, if (on) Color.Transparent else Nova.Signal.copy(alpha = .45f), Nova.Button).clickable(onClick = onClick)
            .semantics { contentDescription = if (on) "Position partagée. Toucher pour arrêter ou changer" else "Partager ma position" },
        contentAlignment = Alignment.Center,
    ) {
        // Un point, et des ondes de chaque côté.
        Canvas(Modifier.size(26.dp)) {
            val u = size.width / 26f
            drawCircle(ink, 3.2f * u, center)
            for (r in listOf(7.2f, 11.4f)) for (a in listOf(-42f, 138f)) drawArc(ink, a, 84f, false, Offset(center.x - r * u, center.y - r * u), Size(2 * r * u, 2 * r * u), style = Stroke(2.1f * u, cap = StrokeCap.Round))
        }
    }
}

private fun send(context: Context, s: Share) {
    val text = "Suivez ma position jusqu'à ${ShareService.until(s.end)} : ${s.link(Repository.site)}"
    runCatching { context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), "Envoyer le lien")) }
}

@Composable
fun SharePanel(modifier: Modifier, onClose: () -> Unit) {
    val share by ShareSession.state.collectAsStateWithLifecycle()
    val status by ShareSession.status.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var editing by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var copied by remember { mutableStateOf(false) }

    fun apply(end: Long, every: Int, image: Boolean) {
        if (busy) return
        busy = true; error = null
        scope.launch {
            Repository.attempt { if (share == null) ShareSession.start(end, every, image) else ShareSession.change(end, every, image) }
                .onSuccess { if (!editing) ShareSession.state.value?.let { send(context, it) }; editing = false; ShareForm.advanced = false }.onFailure { error = Repository.explain(it) }
            busy = false
        }
    }

    Column(modifier.statusBarsPadding().navigationBarsPadding().imePadding().padding(12.dp).fillMaxWidth().panel(Nova.LineStrong).padding(16.dp)) {
        val s = share
        Row(verticalAlignment = Alignment.CenterVertically) {
            Strong(if (s == null) "Partager ma position" else if (editing) "Options du partage" else "Position partagée", Modifier.weight(1f), size = 17.sp)
            Action(if (editing) "Retour" else "Fermer", color = Nova.Muted) { if (editing) { editing = false; ShareForm.advanced = false } else onClose() }
        }
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
            Spacer(Modifier.height(12.dp))
            if (s != null && !editing) {
                var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
                LaunchedEffect(Unit) { while (true) { delay(1000); now = System.currentTimeMillis() } }
                Body("Jusqu'à ${ShareService.until(s.end)}, ${rhythm(s.every)}.")
                val ago = (now - status.sentAt).coerceAtLeast(0) / 1000.0
                Body(status.problem ?: if (status.sentAt == 0L) "Premier envoi…" else "Dernier envoi il y a ${if (ago < 60) "${ago.toInt()} s" else formatDuration(ago)}.", Modifier.padding(top = 4.dp), color = if (status.problem != null) Nova.Warn else Nova.Muted, size = 13.sp)
                Spacer(Modifier.height(14.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Action("Envoyer le lien", Modifier.weight(1f), filled = true) { send(context, s) }
                    Action(if (copied) "Copié" else "Copier") { context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Nova-Maps", s.link(Repository.site))); copied = true }
                }
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Action("Changer les options", Modifier.weight(1f), color = Nova.Ink) { editing = true; error = null }
                    Action("Arrêter", color = Nova.Offline) { ShareSession.stop(); onClose() }
                }
                return@Column
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for ((minutes, label) in listOf(15 to "15 min", 30 to "30 min", 60 to "1 h")) Action(label, Modifier.weight(1f), enabled = !busy) { apply(System.currentTimeMillis() + minutes * 60_000L, 15, false) }
                Chip("Avancé", ShareForm.advanced, Modifier.heightIn(min = 48.dp)) { ShareForm.advanced = !ShareForm.advanced }
            }
            if (!ShareForm.advanced) Body(if (s == null) "Votre position part toutes les 15 secondes, avec la vitesse et l'itinéraire en cours." else "À partir de maintenant, toutes les 15 secondes. Le lien ne change pas.", Modifier.padding(top = 10.dp), color = Nova.Muted, size = 13.sp)
            else Advanced(s, busy, ::apply)
            if (busy) Body("Un instant…", Modifier.padding(top = 10.dp), color = Nova.Muted, size = 13.sp)
            error?.let { Body(it, Modifier.padding(top = 10.dp), color = Nova.Offline, size = 13.sp) }
            Body("Toute personne qui a le lien peut vous suivre. Il est effacé à la fin du partage.", Modifier.padding(top = 10.dp), color = Nova.Muted, size = 13.sp)
        }
    }
}

private fun rhythm(every: Int) = when { every < 60 -> "une position toutes les $every secondes"; every == 60 -> "une position par minute"; every == 3600 -> "une position par heure"; else -> "une position toutes les ${every / 60} minutes" }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Advanced(current: Share?, busy: Boolean, apply: (Long, Int, Boolean) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var days by remember { mutableIntStateOf(0) }
    var hours by remember { mutableIntStateOf(2) }
    var minutes by remember { mutableIntStateOf(0) }
    val later = remember { Instant.now().plusSeconds(7200).atZone(ZONE) }
    var date by remember { mutableStateOf(later.toLocalDate()) }
    var hour by remember { mutableIntStateOf(later.hour) }
    var minute by remember { mutableIntStateOf(later.minute) }
    var calendar by remember { mutableStateOf(false) }
    var every by remember { mutableIntStateOf(current?.every?.takeIf { it > 15 } ?: 900) }
    var image by remember { mutableStateOf(current?.image ?: false) }
    var version by remember { mutableLongStateOf(0) }
    var note by remember { mutableStateOf("") }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) scope.launch {
            note = "Import…"
            runCatching { withContext(Dispatchers.IO) { Cursor.import(context, uri, Cursor.SHARE) } }.onSuccess { version = it; image = true; note = "" }
                .onFailure { note = (it as? IllegalArgumentException)?.message ?: "Image illisible. Essayez un PNG, un JPEG ou un WebP." }
        }
    }

    @Composable fun title(t: String) { Spacer(Modifier.height(14.dp)); Body(t, color = Nova.Muted, size = 13.sp); Spacer(Modifier.height(6.dp)) }
    title("Durée")
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Chip("Pendant", !ShareForm.until) { ShareForm.until = false }; Chip("Jusqu'à", ShareForm.until) { ShareForm.until = true } }
    Spacer(Modifier.height(10.dp))
    if (!ShareForm.until) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Count("jours", days, 31, Modifier.weight(1f)) { days = it }; Count("heures", hours, 99, Modifier.weight(1f)) { hours = it }; Count("minutes", minutes, 999, Modifier.weight(1f)) { minutes = it }
    } else Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        DayCell(date, Modifier.weight(1.3f)) { calendar = true }; Count("heure", hour, 23, Modifier.weight(1f), 2) { hour = it }; Count("minute", minute, 59, Modifier.weight(1f), 2) { minute = it }
    }
    title("Envoyer la position toutes les")
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) { for ((s, label) in RHYTHMS) Chip(label, s == every) { every = s } }
    title("Sur la carte de ceux qui suivent")
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        fun choose() { note = ""; runCatching { pick.launch("image/*") }.onFailure { note = "Aucune appli pour choisir une image." } }
        Chip("La flèche", !image) { image = false }
        Chip("Une image", image) { if (Cursor.has(context, Cursor.SHARE)) image = true else choose() }
        if (image) {
            remember(version) { Cursor.picture(context, Cursor.SHARE, 120)?.asImageBitmap() }?.let { Image(it, "Votre image", Modifier.size(40.dp)) }
            Chip("Changer", false) { choose() }
        }
    }
    if (note.isNotBlank()) Body(note, Modifier.padding(top = 6.dp), color = Nova.Warn, size = 13.sp)

    val now = System.currentTimeMillis()
    val end = if (ShareForm.until) date.atTime(hour, minute).atZone(ZONE).toInstant().toEpochMilli() else now + ((days * 24L + hours) * 60 + minutes) * 60_000L
    val wrong = when { end < now + 60_000 -> if (ShareForm.until) "Cette heure est déjà passée." else "Choisissez une durée."; end > now + LONGEST -> "Un mois au plus."; else -> null }
    Spacer(Modifier.height(14.dp))
    Action(if (current == null) "Partager" else "Appliquer", Modifier.fillMaxWidth(), filled = true, enabled = wrong == null && !busy) { apply(end, every, image) }
    Body(wrong ?: "Fin : ${ShareService.until(end)}", Modifier.padding(top = 6.dp), color = if (wrong != null) Nova.Warn else Nova.Muted, size = 13.sp)

    if (calendar) {
        val today = LocalDate.now().atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        val state = rememberDatePickerState(date.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(), selectableDates = object : SelectableDates { override fun isSelectableDate(utcTimeMillis: Long) = utcTimeMillis in today..today + LONGEST })
        DatePickerDialog({ calendar = false }, { Action("Choisir", filled = true) { state.selectedDateMillis?.let { date = Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate() }; calendar = false } }) { DatePicker(state, showModeToggle = false) }
    }
}

/** Une case à chiffres. La toucher sélectionne tout : on tape le nouveau nombre par-dessus. */
@Composable
fun Count(label: String, value: Int, max: Int, modifier: Modifier, digits: Int = 1, onChange: (Int) -> Unit) = Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
    fun shown(n: Int) = "$n".padStart(digits, '0')
    var text by remember { mutableStateOf(TextFieldValue(shown(value))) }
    var focused by remember { mutableStateOf(false) }
    Cell(if (focused) Nova.Signal else Nova.LineStrong) {
        BasicTextField(text, { t -> val n = t.text.filter(Char::isDigit).take("$max".length); if ((n.toIntOrNull() ?: 0) <= max) { val new = n != text.text; text = t.copy(n, if (n == t.text) t.selection else TextRange(n.length)); if (new) onChange(n.toIntOrNull() ?: 0) } },
            Modifier.fillMaxWidth().semantics { contentDescription = label }.onFocusChanged { f ->
                if (f.isFocused && !focused) text = text.copy(selection = TextRange(0, text.text.length))
                if (!f.isFocused && focused) text = TextFieldValue(shown(text.text.toIntOrNull() ?: 0))
                focused = f.isFocused
            }, singleLine = true,
            textStyle = TextStyle(color = Nova.Ink, fontSize = 18.sp, fontFamily = Nova.Sans, textAlign = TextAlign.Center), cursorBrush = SolidColor(Nova.Signal), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
    }
    Body(label, Modifier.padding(top = 4.dp), color = Nova.Muted, size = 12.sp)
}

@Composable
private fun Cell(line: Color, modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) =
    Box(modifier.fillMaxWidth().clip(Nova.Button).background(Nova.Raised).border(1.dp, line, Nova.Button).padding(vertical = 12.dp), contentAlignment = Alignment.Center, content = content)

/** Une case de même taille, qui ouvre le calendrier. */
@Composable
private fun DayCell(date: LocalDate, modifier: Modifier, onClick: () -> Unit) = Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
    Cell(Nova.LineStrong, Modifier.clickable(onClickLabel = "Choisir le jour", onClick = onClick)) { Body(date.format(DateTimeFormatter.ofPattern("EEE d MMM", Locale.FRANCE)), size = 18.sp, lines = 1) }
    Body("jour", Modifier.padding(top = 4.dp), color = Nova.Muted, size = 12.sp)
}
