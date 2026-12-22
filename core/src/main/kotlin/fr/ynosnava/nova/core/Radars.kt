package fr.ynosnava.nova.core

import kotlin.math.abs
import kotlin.math.absoluteValue

/**
 * Contrôles automatiques fixes, d'après la liste officielle du ministère de l'Intérieur.
 *
 * L'article R413-15 du Code de la route interdit d'informer de la localisation d'un radar. L'appli
 * ne montre donc jamais le point : elle signale une **zone de danger** de 300 m en ville, 2 km sur
 * route et 4 km sur autoroute, où le radar peut se trouver n'importe où.
 */
data class Radar(val id: String, val type: String, val limit: Int, val at: LatLon)

data class DangerZone(val id: String, val center: LatLon, val radius: Double)

object Radars {
    const val URL = "https://www.data.gouv.fr/api/1/datasets/r/17f7cfd9-a5fe-4b6a-9f5d-3625feaa396e"

    fun parse(csv: String): List<Radar> = csv.lineSequence().drop(1).mapNotNull { line ->
        val c = line.trim().split(';')
        if (c.size < 6) return@mapNotNull null
        val lat = c[4].trim().replace(',', '.').toDoubleOrNull() ?: return@mapNotNull null
        val lon = c[5].trim().replace(',', '.').toDoubleOrNull() ?: return@mapNotNull null
        if (lat == 0.0 || lat !in -90.0..90.0 || lon !in -180.0..180.0) return@mapNotNull null
        Radar(c[0].trim(), c[1].trim(), c[3].trim().toIntOrNull() ?: 0, LatLon(lat, lon))
    }.toList()

    private fun zoneLength(limit: Int) = when { limit >= 110 -> 4000.0; limit >= 70 -> 2000.0; else -> 300.0 }

    /** Entre 0,15 et 0,85, toujours le même pour un radar donné : la zone ne trahit pas son centre. */
    private fun shift(id: String): Double = 0.15 + 0.7 * ((id.hashCode() * 31 xor 0x5bd1e995).absoluteValue % 1000) / 1000.0

    fun zone(r: Radar): DangerZone {
        val radius = zoneLength(r.limit) / 2
        val center = offset(r.at, radius * abs(shift(r.id) - 0.5) * 2, shift(r.id + "cap") * 500 % 360)
        return DangerZone(r.id, center, radius)
    }

    /** Les zones rencontrées par un itinéraire, fusionnées quand elles se touchent. */
    fun along(route: Route, radars: List<Radar>): List<Hazard> {
        val pts = route.path.points
        val minLat = pts.minOf { it.lat } - 0.002; val maxLat = pts.maxOf { it.lat } + 0.002
        val minLon = pts.minOf { it.lon } - 0.003; val maxLon = pts.maxOf { it.lon } + 0.003
        val raw = radars.asSequence()
            .filter { it.at.lat in minLat..maxLat && it.at.lon in minLon..maxLon }
            .mapNotNull { r ->
                // Certaines coordonnées officielles n'ont que trois décimales, soit 50 m d'écart.
                val p = route.path.project(r.at)?.takeIf { it.offset < 60 } ?: return@mapNotNull null
                val len = zoneLength(maxOf(r.limit, route.limitAt(p.along)))
                val start = p.along - len * shift(r.id)
                Hazard(start.coerceAtLeast(0.0), (start + len).coerceAtMost(route.length))
            }.sortedBy { it.start }
        val out = ArrayList<Hazard>()
        for (h in raw) {
            val last = out.lastOrNull()
            if (last != null && h.start <= last.end) out[out.lastIndex] = Hazard(last.start, maxOf(last.end, h.end)) else out += h
        }
        return out
    }
}
