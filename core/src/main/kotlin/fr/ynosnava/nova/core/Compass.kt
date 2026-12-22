package fr.ynosnava.nova.core

import kotlin.math.atan2
import kotlin.math.hypot

/** La direction visée par le téléphone, calculée depuis sa matrice de rotation (repère est, nord, ciel). */
object Compass {
    /**
     * [turns] : la rotation de l'écran, en quarts de tour. À plat, c'est le haut de l'écran qui
     * indique la direction ; tenu debout, c'est son dos. La somme des deux marche entre les deux.
     */
    fun heading(m: FloatArray, turns: Int): Double? {
        val (c, k) = when (turns and 3) { 0 -> 1 to 1; 1 -> 0 to 1; 2 -> 1 to -1; else -> 0 to -1 }
        val east = (k * m[c] - m[2]).toDouble(); val north = (k * m[3 + c] - m[5]).toDouble()
        if (hypot(east, north) < .15) return null
        return (Math.toDegrees(atan2(east, north)) + 360) % 360
    }

    /** L'écart signé de [a] à [b], entre -180 et 180. */
    fun turn(a: Double, b: Double): Double = ((b - a) % 360 + 540) % 360 - 180

    /** Adoucit les tremblements du capteur. */
    fun smooth(old: Double?, new: Double, k: Double = .15): Double = if (old == null) new else (old + turn(old, new) * k + 360) % 360
}
