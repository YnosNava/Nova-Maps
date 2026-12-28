package fr.ynosnava.nova.core

import kotlin.math.max

data class Fix(val at: LatLon, val speed: Double, val bearing: Double?, val accuracy: Double, val timeMs: Long)

data class Hazard(val start: Double, val end: Double)

data class Guidance(
    val position: LatLon,
    val bearing: Double,
    val along: Double,
    val remainingDistance: Double,
    val remainingTime: Double,
    val next: Step?,
    val nextDistance: Double,
    val afterNext: Step?,
    val lanes: LaneGroup?,
    val limit: Int,
    val road: String,
    val nextToll: Double?,
    /** Dans une zone radar : la distance qui reste jusqu'à sa fin ; null : hors zone. */
    val hazard: Double?,
    val offRoute: Boolean,
    val arrived: Boolean,
    /** À dire maintenant, ou null. */
    val announce: String?,
)

/** Suit la position le long d'un itinéraire. Aucune dépendance Android : tout se teste. */
class Navigator(val route: Route, val hazards: List<Hazard> = emptyList()) {
    private var along = 0.0
    private var strayed = 0
    private var started = false
    private val said = HashSet<String>()

    private val tolerance = when (route.mode) { TravelMode.CAR -> 45.0; TravelMode.BIKE -> 35.0; else -> 30.0 }
    private val arrival = if (route.mode == TravelMode.CAR) 35.0 else 20.0

    fun update(fix: Fix): Guidance {
        val path = route.path
        // On cherche d'abord près de la dernière position : un tracé peut repasser au même endroit.
        val window = max(150.0, fix.speed * 12)
        var p = if (started) path.project(fix.at, along - 40, along + window) else null
        if (p == null || p.offset > tolerance) p = listOfNotNull(p, path.project(fix.at)).minBy { it.offset }
        val limitOff = tolerance + fix.accuracy.coerceIn(0.0, 40.0)
        // À contresens et en mouvement : on est sur la mauvaise chaussée, même tout près du tracé.
        val wrongWay = fix.bearing != null && fix.speed > 4 && bearingGap(fix.bearing, path.bearingAt(p.along)) > 120
        if (p.offset > limitOff || wrongWay) strayed++ else { strayed = 0; along = p.along; started = true }
        val off = strayed >= 4

        val remaining = (path.length - along).coerceAtLeast(0.0)
        val arrived = remaining < arrival && !off
        val nextIndex = route.steps.indexOfFirst { it.along > along + 3 && it.turn != Turn.DEPART }
        val next = route.steps.getOrNull(nextIndex)
        val current = if (nextIndex > 0) route.steps[nextIndex - 1] else route.steps.last()
        val nextDistance = (next?.along ?: path.length) - along
        val snapped = strayed == 0
        val limit = if (route.mode == TravelMode.CAR) route.limitAt(along) else 0
        val zone = hazards.firstOrNull { along <= it.end }
        val ahead = zone?.let { max(0.0, it.start - along) }?.takeIf { it < 1000 }
        return Guidance(
            position = if (snapped) p.point else fix.at,
            bearing = if (snapped) path.bearingAt(along) else fix.bearing ?: path.bearingAt(along),
            along = along,
            remainingDistance = remaining,
            remainingTime = remainingTime(nextIndex, nextDistance),
            next = next,
            nextDistance = nextDistance,
            afterNext = route.steps.getOrNull(nextIndex + 1)?.takeIf { next != null && it.along - next.along < if (limit >= 90) 600 else 200 },
            lanes = lanesAhead(limit, next),
            limit = limit,
            road = listOf(current.ref.substringBefore(";").trim(), current.road).filter { it.isNotBlank() }.distinct().joinToString(" · "),
            nextToll = route.tolls.firstOrNull { it > along }?.let { it - along }?.takeIf { route.mode == TravelMode.CAR },
            hazard = zone?.takeIf { ahead == 0.0 }?.let { it.end - along },
            offRoute = off,
            arrived = arrived,
            announce = if (snapped) announce(next, nextIndex, nextDistance, limit, ahead, arrived) else null,
        )
    }

    private fun remainingTime(nextIndex: Int, nextDistance: Double): Double {
        if (nextIndex <= 0) return 0.0
        val current = route.steps[nextIndex - 1]
        val rest = route.steps.drop(nextIndex).sumOf { it.duration }
        val span = (route.steps[nextIndex].along - current.along).coerceAtLeast(1.0)
        return rest + current.duration * (nextDistance / span).coerceIn(0.0, 1.0)
    }

    private fun lanesAhead(limit: Int, next: Step?): LaneGroup? {
        if (route.mode != TravelMode.CAR) return null
        val reach = if (limit >= 90) 1200.0 else 400.0
        // Rien au-delà de la prochaine manœuvre : ces voies-là concernent la suivante.
        val bound = (next?.along ?: return null) + 3
        return route.lanes.firstOrNull { it.along >= along - 5 }?.takeIf { it.along - along < reach && it.along <= bound }
    }

    /** Les distances où l'on prévient, de la plus lointaine à la plus proche. */
    fun warnings(limit: Int): List<Double> = when (route.mode) {
        TravelMode.CAR -> if (limit >= 90) listOf(2000.0, 1000.0, 300.0) else listOf(500.0, 200.0, 50.0)
        TravelMode.BIKE -> listOf(200.0, 50.0)
        else -> listOf(80.0, 20.0)
    }

    private fun announce(next: Step?, index: Int, dist: Double, limit: Int, hazard: Double?, arrived: Boolean): String? {
        if (arrived) return "Vous êtes arrivé.".takeIf { said.add("arrivée") }
        if (hazard != null) {
            val zone = hazards.indexOfFirst { along <= it.end }
            if (hazard < 500 && said.add("zone$zone")) return "Zone radar."
        }
        if (next == null) return null
        val levels = warnings(limit)
        val level = levels.indexOfLast { dist <= it }
        if (level < 0) return null
        // Franchir un seuil éteint aussi les précédents, pour ne pas annoncer deux fois de suite.
        val fresh = said.add("$index/$level")
        for (k in 0 until level) said.add("$index/$k")
        if (!fresh) return null
        if (level == levels.lastIndex && dist < 100) return next.instruction
        return "Dans ${speakDistance(dist)}, ${next.instruction.replaceFirstChar { it.lowercase() }}"
    }
}
