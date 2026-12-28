package fr.ynosnava.nova.core

import kotlin.math.exp

/** Un cadre d'écran, en pixels. */
data class Box(val left: Int, val top: Int, val right: Int, val bottom: Int) { val width get() = right - left; val height get() = bottom - top }

/**
 * La place que l'hôte laisse à la carte de la voiture. Quand un lecteur de musique s'ouvre à côté du guidage,
 * fair-auto juge le reste trop étroit et annonce l'écran entier : on retrouve alors la vraie place par l'autre
 * cadre qu'il donne, et par la largeur de carte et de boutons vue auparavant.
 */
class CarRoom(private val width: Int, private val height: Int, private val density: Float) {
    private val whole = Box(0, 0, width, height)
    private var visible = whole
    private var stable = whole
    private var card = (width * .4).toInt()
    private var buttons = (72 * density).toInt()

    /** Là où rien ne couvre la carte. */
    var area = whole; private set
    /** Trop étroit pour poser les compteurs à côté des boutons : ils passent dessous. */
    var narrow = false; private set
    /** Le bord droit des compteurs du bas. */
    var gauges = width; private set
    /** Le centre voulu pour votre position. */
    var centerX = width / 2; private set

    fun set(visible: Box? = null, stable: Box? = null) {
        visible?.let { this.visible = if (it.width > 0 && it.height > 0) it else whole }
        stable?.let { this.stable = if (it.width > 0 && it.height > 0) it else whole }
        val v = this.visible; val s = this.stable
        val onRight = s.right < width * .75; val onLeft = !onRight && s.left > width * .25
        if (!onRight && !onLeft) { if (v.left in 1..width / 2) card = v.left; if (s.right < width) buttons = width - s.right }
        // L'écran entier, alors qu'un bord est pris : le repli de l'hôte.
        val lost = v.left == 0 && v.right == width
        area = when {
            onRight && lost -> Box(card, s.top, maxOf(s.right, card + 1), s.bottom)
            onLeft && lost -> Box(s.left, s.top, maxOf(width - card, s.left + 1), s.bottom)
            else -> v
        }
        narrow = (onRight || onLeft) && area.width < width * .3
        // Sous les boutons de la carte, la place est libre.
        gauges = if (narrow && onRight) minOf(width, area.right + buttons) else area.right
        val from = if (narrow && onLeft) maxOf(0, area.left - buttons) else area.left
        val to = if (narrow) maxOf(from + 1, gauges - (GAUGE * density).toInt()) else area.right
        centerX = (from + to) / 2
    }

    private companion object { const val GAUGE = 84 }
}

/** De combien l'image s'incline dans un virage : un peu, du côté où l'on tourne, puis elle se redresse. */
class Lean {
    var angle = 0.0; private set

    /** [turned] : les degrés tournés pendant [seconds]. */
    fun step(turned: Double, seconds: Double): Double {
        if (seconds <= 0) return angle
        val wanted = (turned / seconds * .5).coerceIn(-MOST, MOST)
        angle += (wanted - angle) * (1 - exp(-seconds / .35))
        return angle
    }
    fun reset() { angle = 0.0 }

    private companion object { const val MOST = 16.0 }
}
