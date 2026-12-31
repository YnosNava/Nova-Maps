package fr.ynosnava.nova.map

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PointF
import android.graphics.RectF
import android.graphics.Typeface
import androidx.core.graphics.createBitmap
import fr.ynosnava.nova.core.Lane
import fr.ynosnava.nova.core.LaneArrow
import fr.ynosnava.nova.core.Look
import fr.ynosnava.nova.core.Ring
import fr.ynosnava.nova.core.Skin
import fr.ynosnava.nova.core.Turn
import kotlin.math.cos
import kotlin.math.sin

/** Toutes les icônes sont dessinées ici : les mêmes sur la carte, le téléphone et la voiture. */
object Icons {
    /** Les couleurs en cours. L'écran de la voiture pose les siennes le temps de son dessin : voir [dressed]. */
    var skin: Skin = Skin.of(Look.NOVA, true)
    inline fun <T> dressed(with: Skin, block: () -> T): T { val before = skin; skin = with; try { return block() } finally { skin = before } }

    val VOID get() = skin.void
    val PANEL get() = skin.panel
    val SIGNAL get() = skin.signal
    val ONLINE get() = skin.online
    val OFFLINE get() = skin.offline
    val TEXT get() = skin.ink
    val DIM get() = skin.dim
    val MOTORWAY get() = skin.motorway
    val ROAD get() = skin.road
    /** Un noir et un blanc qui ne changent pas : ombres, contours et textes posés sur une couleur de ligne. */
    const val DARK = 0xFF090A10.toInt()
    const val LIGHT = 0xFFEEF0F6.toInt()
    /** Le violet des bornes électriques : ni un prix, ni une route. */
    val CHARGE get() = if (skin.light) 0xFF6B3FC4.toInt() else 0xFFC4A5FF.toInt()
    /** Le bleu des gyrophares : les zones radar. */
    const val POLICE = 0xFF1746C8.toInt()

    /** La police de l'appli, posée au démarrage. */
    var face: Typeface = Typeface.DEFAULT_BOLD

    private fun draw(w: Int, h: Int, block: Canvas.() -> Unit): Bitmap = createBitmap(w, h).also { Canvas(it).block() }
    private fun stroke(color: Int, width: Float) = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; this.color = color; strokeWidth = width; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    private fun fill(color: Int) = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL; this.color = color }

    /** La flèche du guidage. */
    fun arrow(size: Int, color: Int = skin.route): Bitmap = draw(size, size) {
        scale(size / 48f, size / 48f)
        val p = Path().apply { moveTo(24f, 5f); lineTo(39f, 40f); lineTo(24f, 33f); lineTo(9f, 40f); close() }
        drawPath(p, stroke(DARK, 9f).apply { alpha = 150 })
        drawPath(p, stroke(Color.WHITE, 5f))
        drawPath(p, fill(color))
    }

    /** Le point, quand on ne navigue pas. */
    fun dot(size: Int, color: Int = skin.route): Bitmap = draw(size, size) {
        val c = size / 2f
        drawCircle(c, c, c * 0.95f, fill(color).apply { alpha = 60 })
        drawCircle(c, c, c * 0.55f, fill(Color.WHITE))
        drawCircle(c, c, c * 0.42f, fill(color))
    }

    fun pin(size: Int, color: Int = OFFLINE): Bitmap = draw(size, size) {
        scale(size / 48f, size / 48f)
        val p = Path().apply { moveTo(24f, 46f); cubicTo(12f, 30f, 9f, 25f, 9f, 18f); arcTo(RectF(9f, 3f, 39f, 33f), 180f, 180f); cubicTo(39f, 25f, 36f, 30f, 24f, 46f); close() }
        drawPath(p, stroke(VOID, 3f)); drawPath(p, fill(color)); drawCircle(24f, 18f, 6f, fill(VOID))
    }

    /** Le socle commun des repères : une tuile sombre au trait fin, comme les cartes de l'appli. */
    private fun Canvas.tile(line: Int) {
        val r = RectF(3f, 3f, 45f, 45f)
        drawRoundRect(r, 13f, 13f, fill(PANEL)); drawRoundRect(r, 13f, 13f, stroke(line, 2.6f))
    }

    fun toll(size: Int): Bitmap = draw(size, size) {
        scale(size / 48f, size / 48f)
        tile(TEXT)
        val p = label(27f, TEXT)
        drawText("€", 24f, 24f - (p.ascent() + p.descent()) / 2, p)
    }

    /** Zone radar : un appareil sur son mât et son faisceau. Il marque l'entrée de la zone, jamais le radar. */
    fun radar(size: Int): Bitmap = draw(size, size) {
        scale(size / 48f, size / 48f)
        val r = RectF(3f, 3f, 45f, 45f)
        drawRoundRect(r, 11f, 11f, fill(POLICE)); drawRoundRect(r, 11f, 11f, stroke(Color.WHITE, 2f))
        drawRoundRect(RectF(10f, 14f, 25f, 25f), 3f, 3f, fill(Color.WHITE)); drawCircle(19.5f, 19.5f, 3.1f, fill(POLICE))
        drawLine(15.5f, 25f, 15.5f, 36.5f, stroke(Color.WHITE, 2.8f)); drawLine(11f, 36.5f, 20f, 36.5f, stroke(Color.WHITE, 2.8f))
        for (k in listOf(6.5f, 12f)) drawArc(RectF(25f - k, 19.5f - k, 25f + k, 19.5f + k), -38f, 76f, false, stroke(Color.WHITE, 2.6f))
    }

    /** Une étiquette dont seul le centre s'étire : les coins restent nets quelle que soit la longueur du texte. */
    class Tag(val bitmap: Bitmap, val edge: Float)
    fun tag(px: Float, line: Int, back: Int = PANEL): Tag {
        val s = (24 * px).toInt(); val r = 6 * px; val w = 1.3f * px
        return Tag(draw(s, s) { val f = RectF(w, w, s - w, s - w); drawRoundRect(f, r, r, fill(back)); drawRoundRect(f, r, r, stroke(line, w)) }, r + w)
    }

    /** Bulle de prix : le trait des étiquettes de routes, avec une pointe posée sur la station. */
    fun speech(px: Float, line: Int, back: Int, width: Float = 1.5f): Bitmap = draw((58 * px).toInt(), (46 * px).toInt()) {
        scale(px, px)
        val r = 9f; val l = 1.5f; val t = 1.5f; val e = 56.5f; val f = 37.5f; val m = 29f
        val p = Path().apply {
            moveTo(l + r, t); lineTo(e - r, t); arcTo(RectF(e - 2 * r, t, e, t + 2 * r), -90f, 90f)
            lineTo(e, f - r); arcTo(RectF(e - 2 * r, f - 2 * r, e, f), 0f, 90f)
            lineTo(m + 6f, f); lineTo(m, 44.5f); lineTo(m - 6f, f)
            lineTo(l + r, f); arcTo(RectF(l, f - 2 * r, l + 2 * r, f), 90f, 90f)
            lineTo(l, t + r); arcTo(RectF(l, t, l + 2 * r, t + 2 * r), 180f, 90f); close()
        }
        drawPath(p, fill(back)); drawPath(p, stroke(line, width))
    }

    /** Pastille d'une ligne : ronde pour le métro, carrée adoucie pour le train et le tramway. */
    fun line(px: Float, text: String, color: Int, dark: Boolean, round: Boolean): Bitmap {
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; textSize = 12f; this.color = if (dark) DARK else Color.WHITE; typeface = Typeface.DEFAULT_BOLD }
        val w = maxOf(22f, p.measureText(text) + 11f)
        return draw((w * px).toInt(), (22 * px).toInt()) {
            scale(px, px)
            val r = if (round) 11f else 6f
            drawRoundRect(0f, 0f, w, 22f, r, r, fill(DARK)); drawRoundRect(1f, 1f, w - 1, 21f, r - 1, r - 1, fill(Color.WHITE)); drawRoundRect(2f, 2f, w - 2, 20f, r - 2, r - 2, fill(color))
            drawText(text, w / 2, 15.4f, p)
        }
    }

    /** « + » et « − » de l'écran de la voiture. */
    fun zoom(size: Int, plus: Boolean): Bitmap = draw(size, size) {
        val c = size / 2f; val r = size * .3f; val ink = stroke(LIGHT, size * .11f)
        drawLine(c - r, c, c + r, c, ink); if (plus) drawLine(c, c - r, c, c + r, ink)
    }

    /** Pastille pleine d'un résultat de recherche. */
    fun bubble(size: Int, color: Int): Bitmap = draw(size, size) {
        val c = size / 2f
        drawCircle(c, c, c * .97f, fill(VOID)); drawCircle(c, c, c * .9f, fill(color))
    }

    fun stop(size: Int): Bitmap = draw(size, size) { val c = size / 2f; drawCircle(c, c, c * .9f, fill(VOID)); drawCircle(c, c, c * .62f, fill(Color.WHITE)) }

    private fun label(size: Float, color: Int) = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; textSize = size; this.color = color; typeface = face }

    /** Une flèche coudée, tige en bas, tournée de [angle] degrés (0 = tout droit). */
    private fun Canvas.bent(angle: Float, x: Float, ink: Paint, top: Float = 3f) {
        val head = 5.2f
        if (angle == 0f) {
            drawPath(Path().apply { moveTo(x, 21f); lineTo(x, top + 1); moveTo(x - head, top + head + 1); lineTo(x, top + 1); lineTo(x + head, top + head + 1) }, ink)
            return
        }
        val rad = Math.toRadians(angle.toDouble())
        val len = if (kotlin.math.abs(angle) < 60) 10f else 8.5f
        val py = if (kotlin.math.abs(angle) > 100) 7f else 12f
        val ex = x + (len * sin(rad)).toFloat()
        val ey = py - (len * cos(rad)).toFloat()
        fun wing(d: Double) = Pair(ex - (head * sin(rad + d)).toFloat(), ey + (head * cos(rad + d)).toFloat())
        val a = wing(0.75); val b = wing(-0.75)
        drawPath(Path().apply { moveTo(x, 21f); lineTo(x, py + 2f); quadTo(x, py, x + (2f * sin(rad)).toFloat(), py - (2f * cos(rad)).toFloat()); lineTo(ex, ey); moveTo(a.first, a.second); lineTo(ex, ey); lineTo(b.first, b.second) }, ink)
    }

    private fun Canvas.uturn(ink: Paint, x: Float = 12f) {
        drawPath(Path().apply { moveTo(x + 4.5f, 21f); lineTo(x + 4.5f, 9f); arcTo(RectF(x - 4.5f, 4f, x + 4.5f, 13f), 0f, -180f); lineTo(x - 4.5f, 16f); moveTo(x - 8.5f, 12f); lineTo(x - 4.5f, 16.5f); lineTo(x - .5f, 12f) }, ink)
    }

    /** Le rond-point vu du dessus : le chemin à suivre en plein, le reste en retrait. */
    private fun Canvas.ring(ring: Ring, exit: Int?, color: Int) {
        val x = 12f; val y = 11.6f; val r = 5.4f
        val ink = stroke(color, 2.5f); val ghost = stroke(color, 2.3f).apply { alpha = 90; strokeCap = Paint.Cap.BUTT }
        fun at(swept: Double, d: Float) = Math.toRadians(90 - swept).let { PointF(x + d * cos(it).toFloat(), y + d * sin(it).toFloat()) }
        val box = RectF(x - r, y - r, x + r, y + r); val out = ring.out.toFloat()
        drawArc(box, 90 - out, out - 360, false, ghost)
        for (s in ring.passed) { val a = at(s, r + 1.2f); val b = at(s, r + 4.6f); drawLine(a.x, a.y, b.x, b.y, ghost) }
        val a = at(ring.out, r); val tip = at(ring.out, r + 5.4f)
        drawLine(x, 22.8f, x, y + r, ink); drawArc(box, 90f, -out, false, ink); drawLine(a.x, a.y, tip.x, tip.y, ink)
        val rad = Math.toRadians(90 - ring.out)
        fun wing(d: Double) = PointF(tip.x - (3.4 * cos(rad + d)).toFloat(), tip.y - (3.4 * sin(rad + d)).toFloat())
        val b = wing(.8); val c = wing(-.8)
        drawPath(Path().apply { moveTo(b.x, b.y); lineTo(tip.x, tip.y); lineTo(c.x, c.y) }, ink)
        if (exit != null) drawText("$exit", x, y + 2.4f, label(6.6f, color))
    }

    /** Les voies à même la carte de l'hôte, sans fond ni cadre : pleines pour celles à prendre, en retrait pour les autres. */
    fun lanesCard(lanes: List<Lane>, ink: Int): Bitmap = draw(720, 150) {
        val b = lanes(lanes, 150, ink, ink, bare = true)
        val k = minOf(1f, 716f / b.width)
        val w = b.width * k; val h = b.height * k
        drawBitmap(b, null, RectF(360 - w / 2, 75 - h / 2, 360 + w / 2, 75 + h / 2), Paint(Paint.FILTER_BITMAP_FLAG))
    }

    fun turn(turn: Turn, exit: Int?, size: Int, color: Int = SIGNAL, ring: Ring? = null): Bitmap = draw(size, size) {
        scale(size / 24f, size / 24f)
        val ink = stroke(color, 2.7f)
        val ghost = stroke(color, 2.7f).apply { alpha = 80 }
        when (turn) {
            Turn.DEPART, Turn.STRAIGHT -> bent(0f, 12f, ink)
            Turn.SLIGHT_LEFT -> bent(-42f, 14.5f, ink)
            Turn.LEFT -> bent(-90f, 15f, ink)
            Turn.SHARP_LEFT -> bent(-135f, 15f, ink)
            Turn.SLIGHT_RIGHT -> bent(42f, 9.5f, ink)
            Turn.RIGHT -> bent(90f, 9f, ink)
            Turn.SHARP_RIGHT -> bent(135f, 9f, ink)
            Turn.UTURN -> uturn(ink)
            Turn.FORK_LEFT -> { drawPath(Path().apply { moveTo(12f, 14f); lineTo(18.5f, 5f) }, ghost); bent(-38f, 12f, ink) }
            Turn.FORK_RIGHT -> { drawPath(Path().apply { moveTo(12f, 14f); lineTo(5.5f, 5f) }, ghost); bent(38f, 12f, ink) }
            Turn.EXIT_LEFT -> { drawLine(16f, 21f, 16f, 3f, ghost); bent(-42f, 16f, ink) }
            Turn.EXIT_RIGHT -> { drawLine(8f, 21f, 8f, 3f, ghost); bent(42f, 8f, ink) }
            Turn.MERGE -> { drawPath(Path().apply { moveTo(18f, 21f); quadTo(18f, 15f, 12f, 11f) }, ghost); bent(0f, 12f, ink) }
            Turn.ROUNDABOUT -> if (ring != null) ring(ring, exit, color) else {
                drawCircle(12f, 11f, 7f, ink); drawLine(12f, 18f, 12f, 22.5f, ink)
                if (exit != null) drawText("$exit", 12f, 14.6f, label(10f, color)) else drawCircle(12f, 11f, 1.6f, fill(color))
            }
            Turn.FERRY -> { drawPath(Path().apply { moveTo(3f, 14f); lineTo(21f, 14f); lineTo(18f, 19f); lineTo(6f, 19f); close(); moveTo(8f, 14f); lineTo(8f, 8f); lineTo(16f, 8f); lineTo(16f, 14f) }, ink) }
            Turn.ARRIVE -> { drawLine(6f, 21.5f, 6f, 3f, ink); drawPath(Path().apply { moveTo(6f, 4f); lineTo(19f, 4f); lineTo(16f, 8.5f); lineTo(19f, 13f); lineTo(6f, 13f); close() }, fill(color)) }
        }
    }

    private fun angle(a: LaneArrow): Float = when (a) {
        LaneArrow.SHARP_LEFT -> -135f; LaneArrow.LEFT -> -90f; LaneArrow.SLIGHT_LEFT -> -42f; LaneArrow.STRAIGHT, LaneArrow.UTURN -> 0f
        LaneArrow.SLIGHT_RIGHT -> 42f; LaneArrow.RIGHT -> 90f; LaneArrow.SHARP_RIGHT -> 135f
    }

    /** La chaussée vue du dessus : les bonnes voies allumées, les autres éteintes. */
    fun lanes(lanes: List<Lane>, height: Int, good: Int = SIGNAL, dim: Int = DIM, bare: Boolean = false): Bitmap {
        val unit = height / 28f
        val w = 26f
        return draw((lanes.size * w * unit).toInt() + 1, height) {
            scale(unit, unit)
            lanes.forEachIndexed { i, lane ->
                save(); translate(i * w, 0f)
                if (lane.good && !bare) drawRoundRect(RectF(1.5f, 0.5f, w - 1.5f, 27.5f), 4f, 4f, fill(good).apply { alpha = 45 })
                if (i > 0) drawLine(0f, 3f, 0f, 25f, stroke(dim, .8f).apply { if (bare) alpha = 90; pathEffect = android.graphics.DashPathEffect(floatArrayOf(3f, 3f), 0f) })
                translate(1f, 2f)
                val arrows = lane.arrows.ifEmpty { listOf(LaneArrow.STRAIGHT) }
                // La flèche à suivre se dessine en dernier, par-dessus les autres.
                for (a in arrows.sortedBy { it == lane.use }) {
                    val take = lane.good && (lane.use == null || a == lane.use)
                    val ink = stroke(if (take) good else dim, 2.8f)
                    // La flèche entière pâlit d'un bloc : ses traits ne ressortent pas là où ils se croisent.
                    if (bare && !take) saveLayerAlpha(null, 95)
                    val t = angle(a)
                    if (a == LaneArrow.UTURN) uturn(ink) else bent(t, if (arrows.size > 1) 12f else 12f - t / 90f * 3f, ink)
                    if (bare && !take) restore()
                }
                restore()
            }
        }
    }
}
