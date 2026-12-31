package fr.ynosnava.nova.core

import kotlin.math.max
import kotlin.math.min

/**
 * Un rond-point vu du dessus, l'entrée en bas. Chaque sortie est repérée par l'angle parcouru
 * depuis l'entrée, dans le sens de la marche : 90 à droite, 180 en face, 270 à gauche.
 * [passed] : les sorties laissées de côté ; [out] : la vôtre.
 */
data class Ring(val passed: List<Double>, val out: Double) {
    companion object {
        /** [heading] : cap à l'entrée ; [passed] et [out] : caps des sorties ; [number] : le rang annoncé de la vôtre. */
        fun of(heading: Double, passed: List<Double>, out: Double, number: Int?): Ring {
            fun swept(b: Double) = ((180 - (b - heading)) % 360 + 360) % 360
            val exits = (number ?: (passed.size + 1)).coerceIn(1, 9)
            val gap = min(34.0, 280.0 / exits)
            val end = swept(out).let { if (exits > 1 && it < 60) 322.0 else it }
            // Si le compte n'y est pas, les sorties se répartissent : mieux vaut un schéma simple qu'un faux.
            val at = (if (passed.size == exits - 1) passed.map(::swept) else List(exits - 1) { end * (it + 1) / exits }).toMutableList()
            at += end
            // Elles se suivent dans l'ordre, sans se toucher, entre l'entrée et l'entrée.
            for (i in at.indices) {
                if (i < exits - 1 && at[i] > 322) at[i] = 0.0
                at[i] = max(at[i], if (i == 0) 35.0 else at[i - 1] + gap)
            }
            var limit = 322.0
            for (i in at.indices.reversed()) { at[i] = min(at[i], limit); limit = at[i] - gap }
            return Ring(at.dropLast(1), at.last())
        }
    }
}
