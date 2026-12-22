package fr.ynosnava.nova.core

import java.time.Duration
import java.time.Instant

/**
 * Les remplacements voulus d'office. [swaps] : le bus par le vélo, le tram par la marche…
 * [longWalk] : au-delà de tant de minutes à pied, prendre le vélo (0 = jamais).
 * [limit] : ne rien remplacer si l'étape nouvelle dépasse tant de minutes.
 */
data class SwapRules(val swaps: Map<LegKind, LegKind> = emptyMap(), val longWalk: Int = 0, val limit: Int = 30) {
    val active: Boolean get() = swaps.isNotEmpty() || longWalk > 0
}

/** Remplace un morceau de trajet (bus → vélo, marche → bus…) et recale les horaires. */
object JourneyEditor {
    /**
     * Les étapes à remplacer d'un bloc. Un bus changé en vélo emporte la marche vers l'arrêt et
     * depuis l'arrêt : on pédale de porte à porte, pas d'un poteau à l'autre.
     */
    fun span(journey: Journey, index: Int): IntRange {
        if (journey.legs[index].kind.street) return index..index
        var a = index
        var b = index
        if (a > 0 && journey.legs[a - 1].kind.street) a--
        if (b < journey.legs.lastIndex && journey.legs[b + 1].kind.street) b++
        return a..b
    }

    /**
     * Le prochain bloc à remplacer d'office à partir de l'étape [from]. Deux bus qui se suivent
     * forment un seul bloc : on ne descend pas de vélo entre les deux.
     */
    fun nextSwap(journey: Journey, rules: SwapRules, from: Int): Pair<IntRange, LegKind>? {
        val legs = journey.legs
        fun target(i: Int) = legs.getOrNull(i)?.let { rules.swaps[it.kind] }
        for (i in from..legs.lastIndex) {
            val to = target(i)
            if (to != null) {
                val a = if (i > from && legs[i - 1].kind.street) i - 1 else i
                var b = i
                while (true) {
                    if (target(b + 1) == to) b++
                    else if (legs.getOrNull(b + 1)?.kind?.street == true) { b++; if (target(b + 1) == to) b++ else break }
                    else break
                }
                return a..b to to
            }
            // Cette marche partira avec le bloc suivant s'il est remplacé.
            if (rules.longWalk > 0 && legs[i].kind == LegKind.WALK && legs[i].duration.toMinutes() >= rules.longWalk && target(i + 1) == null) return i..i to LegKind.BIKE
        }
        return null
    }

    /** [missed] est l'étape dont le départ est manqué : tout ce qui suit est à recalculer. */
    data class Result(val journey: Journey, val missed: Int?)

    fun street(kind: LegKind, from: StopCall, to: StopCall, start: Instant, duration: Duration, shape: List<LatLon>, distance: Double) =
        Leg(kind, from.copy(time = start, scheduled = start), to.copy(time = start + duration, scheduled = start + duration), start, start + duration, shape = shape, distance = distance)

    fun replace(journey: Journey, span: IntRange, by: List<Leg>): Result =
        retime(Journey(journey.legs.take(span.first) + by + journey.legs.drop(span.last + 1), journey.source))

    private fun Leg.shift(start: Instant): Leg {
        val end = start + duration
        return copy(from = from.copy(time = start, scheduled = start), to = to.copy(time = end, scheduled = end), start = start, end = end)
    }

    fun retime(journey: Journey): Result {
        val legs = journey.legs.toMutableList()
        val firstRide = legs.indexOfFirst { !it.kind.street }
        // Avant le premier transport : partir le plus tard possible.
        if (firstRide > 0) {
            var end = legs[firstRide].start
            for (i in firstRide - 1 downTo 0) {
                legs[i] = legs[i].shift(end - legs[i].duration)
                end = legs[i].start
            }
        }
        for (i in maxOf(1, firstRide + 1)..legs.lastIndex) {
            val ready = legs[i - 1].end
            if (legs[i].kind.street) legs[i] = legs[i].shift(ready)
            else if (legs[i].start < ready) return Result(Journey(legs, journey.source), i)
        }
        // On ne remonte pas le temps : si le départ calé tombe avant l'heure voulue, l'appelant replanifie.
        return Result(Journey(legs, journey.source), null)
    }
}
