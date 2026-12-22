package fr.ynosnava.nova.core

import java.time.Duration
import java.time.Instant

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
