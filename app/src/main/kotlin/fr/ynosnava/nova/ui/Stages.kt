package fr.ynosnava.nova.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import kotlin.math.roundToInt

private val ROW = 46.dp

/** Une ligne du trajet. [fixed] : ni croix, ni poignée. */
class Stage(val tag: String, val name: String, val removable: Boolean)

/**
 * Les points du trajet, dans l'ordre. La poignée de droite les fait glisser : la ligne tenue suit le
 * doigt, les autres s'écartent, et l'ordre ne change qu'au relâchement.
 */
@Composable
fun StageList(list: List<Stage>, onTap: ((Int) -> Unit)?, onMove: (Int, Int) -> Unit, onRemove: (Int) -> Unit) {
    val row = with(LocalDensity.current) { ROW.toPx() }
    var held by remember { mutableStateOf<Int?>(null) }
    var pull by remember { mutableFloatStateOf(0f) }
    val move by rememberUpdatedState(onMove)
    val count by rememberUpdatedState(list.size)
    fun target() = held?.let { (it + (pull / row).roundToInt()).coerceIn(0, count - 1) }
    Column(Modifier.fillMaxWidth().heightIn(max = ROW * 4).verticalScroll(rememberScrollState())) {
        list.forEachIndexed { i, s ->
            val h = held; val t = target()
            val shift = when { h == null || t == null -> 0f; i == h -> pull; i in (h + 1)..t -> -row; i in t until h -> row; else -> 0f }
            // Au relâchement, les lignes sont déjà à leur place : surtout ne pas les animer en retour.
            val eased by animateFloatAsState(shift, if (h == null || i == h) androidx.compose.animation.core.snap() else androidx.compose.animation.core.tween(140), label = "")
            Row(
                Modifier.zIndex(if (i == h) 1f else 0f).graphicsLayer { translationY = if (h == null) 0f else if (i == h) pull else eased }
                    .fillMaxWidth().height(ROW).then(if (i == h) Modifier.clip(Nova.Button).background(Nova.Raised) else Modifier)
                    .then(if (onTap != null) Modifier.clickable { onTap(i) } else Modifier).padding(start = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Strong(s.tag, Modifier.width(34.dp), color = Nova.Signal, size = 14.sp)
                Body(s.name, Modifier.weight(1f), size = 16.sp, weight = FontWeight.Medium, lines = 1)
                if (s.removable) Box(Modifier.size(40.dp, ROW).clickable { onRemove(i) }.semantics { contentDescription = "Retirer ${s.name}" }, contentAlignment = Alignment.Center) {
                    Canvas(Modifier.size(12.dp)) { drawLine(Nova.Muted, Offset.Zero, Offset(size.width, size.height), 2.dp.toPx(), StrokeCap.Round); drawLine(Nova.Muted, Offset(size.width, 0f), Offset(0f, size.height), 2.dp.toPx(), StrokeCap.Round) }
                }
                if (list.size > 2 || onTap == null && list.size > 1) Box(
                    Modifier.size(44.dp, ROW).semantics {
                        contentDescription = "Déplacer ${s.name}"
                        customActions = listOfNotNull(
                            if (i > 0) CustomAccessibilityAction("Monter") { move(i, i - 1); true } else null,
                            if (i < list.lastIndex) CustomAccessibilityAction("Descendre") { move(i, i + 1); true } else null,
                        )
                    }.pointerInput(i) {
                        detectDragGestures(
                            onDragStart = { held = i; pull = 0f },
                            onDragEnd = { val to = target(); held = null; pull = 0f; if (to != null && to != i) move(i, to) },
                            onDragCancel = { held = null; pull = 0f },
                        ) { change, by -> change.consume(); pull = (pull + by.y).coerceIn(-i * row, (count - 1 - i) * row) }
                    },
                    contentAlignment = Alignment.Center,
                ) { Canvas(Modifier.size(18.dp, 12.dp)) { for (k in 0..2) { val y = size.height * k / 2; drawLine(if (i == h) Nova.Signal else Nova.Muted, Offset(0f, y), Offset(size.width, y), 2.dp.toPx(), StrokeCap.Round) } } }
            }
        }
    }
}

@Composable
fun AddStage(modifier: Modifier = Modifier, onClick: () -> Unit) = Row(modifier.fillMaxWidth().height(42.dp).clickable(onClick = onClick).padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
    Strong("+", Modifier.width(34.dp), color = Nova.Signal, size = 18.sp); Body("Ajouter une étape", color = Nova.Signal, size = 15.sp)
}
