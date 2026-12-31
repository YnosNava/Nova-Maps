package fr.ynosnava.nova.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import fr.ynosnava.nova.R
import fr.ynosnava.nova.core.LegKind
import fr.ynosnava.nova.core.Look
import fr.ynosnava.nova.core.Skin
import fr.ynosnava.nova.core.Ring
import fr.ynosnava.nova.core.Turn
import fr.ynosnava.nova.map.Icons

/** Les couleurs du thème choisi. Les changer redessine tout l'écran. */
object Nova {
    var skin by mutableStateOf(Skin.of(Look.NOVA, true))
        private set
    fun wear(value: Skin) { if (value !== skin) { Icons.skin = value; skin = value } }
    val Void get() = Color(skin.void)
    val Panel get() = Color(skin.panel)
    val Raised get() = Color(skin.raised)
    val Line get() = if (skin.light) Color(0x1F000000) else Color(0x17FFFFFF)
    val LineStrong get() = if (skin.light) Color(0x3D000000) else Color(0x2EFFFFFF)
    /** Textes et traits d'accent. */
    val Signal get() = Color(skin.signal)
    /** Fond des boutons pleins et des choix actifs, et ce qui s'écrit dessus. */
    val Fill get() = Color(skin.fill)
    val OnFill get() = Color(skin.onFill)
    val Online get() = Color(skin.online)
    val Offline get() = Color(skin.offline)
    val Warn get() = Color(skin.warn)
    val Ink get() = Color(skin.ink)
    val Muted get() = Color(skin.muted)
    val Over get() = Color(skin.over)
    /** Une seule police partout : Inter. */
    val Sans = FontFamily(Font(R.font.inter_regular, FontWeight.Normal), Font(R.font.inter_medium, FontWeight.Medium), Font(R.font.inter_semibold, FontWeight.SemiBold))
    val Card = RoundedCornerShape(14.dp)
    val Button = RoundedCornerShape(8.dp)
}

/** Les composants d'Android (horloge, calendrier) écrivent eux aussi en Inter. */
private val TYPE = androidx.compose.material3.Typography().run {
    fun TextStyle.inter() = copy(fontFamily = Nova.Sans)
    copy(
        displayLarge.inter(), displayMedium.inter(), displaySmall.inter(), headlineLarge.inter(), headlineMedium.inter(), headlineSmall.inter(), titleLarge.inter(), titleMedium.inter(),
        titleSmall.inter(), bodyLarge.inter(), bodyMedium.inter(), bodySmall.inter(), labelLarge.inter(), labelMedium.inter(), labelSmall.inter(),
    )
}

@Composable
fun NovaTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        typography = TYPE,
        colorScheme = (if (Nova.skin.light) lightColorScheme() else darkColorScheme()).copy(
            primary = Nova.Signal, onPrimary = Nova.Panel, secondary = Nova.Online, background = Nova.Void, onBackground = Nova.Ink,
            surface = Nova.Panel, onSurface = Nova.Ink, surfaceVariant = Nova.Raised, onSurfaceVariant = Nova.Muted, outline = Nova.LineStrong, error = Nova.Offline,
            surfaceContainerHigh = Nova.Panel, surfaceContainerHighest = Nova.Raised, primaryContainer = Nova.Fill, onPrimaryContainer = Nova.OnFill,
        ),
    ) { androidx.compose.runtime.CompositionLocalProvider(androidx.compose.material3.LocalTextStyle provides TextStyle(fontFamily = Nova.Sans, color = Nova.Ink, fontSize = 15.sp), content = content) }
}

@Composable
fun Body(text: String, modifier: Modifier = Modifier, color: Color = Nova.Ink, size: TextUnit = 15.sp, weight: FontWeight = FontWeight.Normal, lines: Int = Int.MAX_VALUE) =
    Text(text, modifier, color = color, fontSize = size, fontWeight = weight, fontFamily = Nova.Sans, maxLines = lines, overflow = TextOverflow.Ellipsis, lineHeight = size * 1.35f)

/** Des chiffres tous de même largeur : une durée qui change ne fait pas trembler le reste. */
private val FIGURES = TextStyle(fontFeatureSettings = "tnum")

/** Titres, durées, distances : la même police, plus grasse. */
@Composable
fun Strong(text: String, modifier: Modifier = Modifier, color: Color = Nova.Ink, size: TextUnit = 15.sp, bold: Boolean = true, lines: Int = 1) =
    Text(text, modifier, color = color, fontSize = size, fontWeight = if (bold) FontWeight.SemiBold else FontWeight.Medium, fontFamily = Nova.Sans, maxLines = lines, overflow = TextOverflow.Ellipsis, style = FIGURES)

fun Modifier.panel(border: Color = Nova.Line) = clip(Nova.Card).background(Nova.Panel.copy(alpha = 0.97f)).border(1.dp, border, Nova.Card)

/** Un bouton. [tone] : plein = action principale. Jamais plus petit que 48 dp : on le presse en marchant. */
@Composable
fun Action(label: String, modifier: Modifier = Modifier, filled: Boolean = false, color: Color = Nova.Signal, enabled: Boolean = true, onClick: () -> Unit) {
    val shade = if (enabled) color else Nova.Muted
    Box(
        modifier.heightIn(min = 48.dp).clip(Nova.Button).background(if (filled && enabled) (if (color == Nova.Signal) Nova.Fill else shade) else Nova.Raised)
            .border(BorderStroke(1.dp, if (filled) Color.Transparent else shade.copy(alpha = .45f)), Nova.Button).clickable(enabled = enabled, onClick = onClick).padding(horizontal = 16.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) { Strong(label, color = if (filled && enabled) Nova.OnFill else shade, size = 14.sp, bold = filled) }
}

@Composable
fun Chip(label: String, on: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) = Box(
    modifier.heightIn(min = 40.dp).clip(Nova.Button).background(if (on) Nova.Fill.copy(alpha = if (Nova.skin.light) .4f else .16f) else Color.Transparent)
        .border(1.dp, if (on) Nova.Signal else Nova.LineStrong, Nova.Button).clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 9.dp),
    contentAlignment = Alignment.Center,
) { Body(label, color = if (on && !Nova.skin.light) Nova.Signal else Nova.Ink, size = 13.sp, weight = FontWeight.Medium, lines = 1) }

@Composable
fun TurnIcon(turn: Turn, exit: Int?, size: Dp, color: Color = Nova.Signal, modifier: Modifier = Modifier, ring: Ring? = null) {
    val px = with(LocalDensity.current) { size.roundToPx() }
    val bmp = remember(turn, exit, px, color, ring) { Icons.turn(turn, exit, px, color.toArgb(), ring).asImageBitmap() }
    Image(bmp, null, modifier.size(size))
}

fun parseColor(hex: String?, fallback: Color): Color = hex?.let { runCatching { Color(android.graphics.Color.parseColor(it)) }.getOrNull() } ?: fallback

/** L'écusson d'une ligne, à ses couleurs officielles. */
@Composable
fun LineBadge(line: String, color: String?, textColor: String?, kind: LegKind, modifier: Modifier = Modifier) {
    val back = parseColor(color, Nova.Raised)
    // Certains réseaux publient un texte noir sur fond noir : on vérifie le contraste.
    val luminance = back.red * .299f + back.green * .587f + back.blue * .114f
    val wanted = parseColor(textColor, if (luminance > .55f) Color.Black else Color.White)
    val inkLum = wanted.red * .299f + wanted.green * .587f + wanted.blue * .114f
    val ink = if (kotlin.math.abs(inkLum - luminance) < .3f) (if (luminance > .55f) Color.Black else Color.White) else wanted
    Box(modifier.clip(if (kind == LegKind.METRO && line.length <= 2) RoundedCornerShape(50) else RoundedCornerShape(5.dp)).background(back).defaultMinSize(minWidth = 28.dp, minHeight = 28.dp).padding(horizontal = 7.dp, vertical = 3.dp), contentAlignment = Alignment.Center) {
        Strong(line.ifBlank { kind.label }, color = ink, size = 13.sp)
    }
}

@Composable
fun Modifier.quietClick(onClick: () -> Unit) = clickable(remember { MutableInteractionSource() }, null, onClick = onClick)
