package fr.ynosnava.nova.core

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlin.math.absoluteValue
import kotlin.math.cos

/**
 * Un contrôle automatique fixe, dans un sens de circulation. [from] et [to] sont des points de la
 * chaussée contrôlée, avant et après l'appareil ; [heading] est null quand le sens est inconnu.
 *
 * L'article R413-15 du Code de la route interdit d'informer de la localisation d'un radar. L'appli
 * ne montre donc jamais le point : elle signale une **zone** de 300 m en ville, 2 km sur route et
 * 4 km sur autoroute, où le radar peut se trouver n'importe où.
 */
class Radar(val id: String, val section: Boolean, val limit: Int, val at: LatLon, val from: LatLon?, val to: LatLon?, val heading: Double?, val roads: List<String>)

object Radars {
    /** Faite par outils/radars.py, d'après la liste officielle et OpenStreetMap. */
    const val URL = "https://raw.githubusercontent.com/YnosNava/Nova-Maps/main/donnees/radars.json"

    fun parse(text: String): List<Radar> = json.parseToJsonElement(text).arr("radars").mapNotNull { e ->
        val c = e as? JsonArray ?: return@mapNotNull null
        fun s(x: JsonElement?) = (x as? JsonPrimitive)?.contentOrNull
        fun n(x: JsonElement?) = (x as? JsonPrimitive)?.doubleOrNull
        fun p(x: JsonElement?) = (x as? JsonArray)?.let { LatLon(n(it.getOrNull(0)) ?: return@let null, n(it.getOrNull(1)) ?: return@let null) }
        Radar(s(c.getOrNull(0)) ?: return@mapNotNull null, s(c.getOrNull(1)) == "t", n(c.getOrNull(2))?.toInt() ?: 0, p(c.getOrNull(3)) ?: return@mapNotNull null,
            p(c.getOrNull(4)), p(c.getOrNull(5)), n(c.getOrNull(6)), (c.getOrNull(7) as? JsonArray).orEmpty().mapNotNull(::s))
    }

    private fun zoneLength(limit: Int) = when { limit >= 110 -> 4000.0; limit >= 70 -> 2000.0; else -> 300.0 }

    /** Entre 0,15 et 0,85, toujours le même pour un radar donné : la zone ne trahit pas son centre. */
    private fun shift(id: String): Double = 0.15 + 0.7 * ((id.hashCode() * 31 xor 0x5bd1e995).absoluteValue % 1000) / 1000.0

    /**
     * Les zones rencontrées par un itinéraire, fusionnées quand elles se touchent. Un radar ne compte
     * que si le tracé franchit son point de sortie, dans son sens : ni la chaussée d'en face, ni une
     * bretelle quittée juste avant, ni un pont ne suffisent.
     */
    fun along(route: Route, radars: List<Radar>): List<Hazard> {
        val pts = route.path.points
        val minLat = pts.minOf { it.lat } - 0.001; val maxLat = pts.maxOf { it.lat } + 0.001
        val minLon = pts.minOf { it.lon } - 0.0015; val maxLon = pts.maxOf { it.lon } + 0.0015
        val raw = radars.asSequence().mapNotNull { r ->
            val gate = r.to ?: r.at
            if (gate.lat !in minLat..maxLat || gate.lon !in minLon..maxLon) return@mapNotNull null
            // Les points d'OpenStreetMap sont sur la chaussée même, comme le tracé ; un boîtier est au bord.
            val p = route.path.project(gate)?.takeIf { it.offset < if (r.to != null) 12 else 25 } ?: return@mapNotNull null
            val span = r.from?.let { distance(it, gate) } ?: 0.0
            // Franchir l'entrée puis la sortie d'un tronçon prouve le sens, même s'il serpente.
            val entry = if (r.section && r.from != null) route.path.project(r.from, 0.0, p.along)?.takeIf { it.offset < 12 && it.along < p.along - 50 }?.along else null
            if (entry == null && r.heading != null && bearingGap(r.heading, route.path.bearingAt(p.along)) > 75) return@mapNotNull null
            if (r.section && r.from != null) {
                val begin = entry ?: (p.along - span)
                return@mapNotNull Hazard((begin - 300).coerceAtLeast(0.0), (p.along + 200).coerceAtMost(route.length))
            }
            val spot = if (r.to == null) p.along else route.path.project(r.at, (p.along - span * 1.5 - 30).coerceAtLeast(0.0), p.along)?.along ?: p.along
            val len = zoneLength(maxOf(r.limit, route.limitAt(spot)))
            val start = spot - len * shift(r.id)
            val road = sameRoad(route, spot)
            Hazard(start.coerceIn(road), (start + len).coerceIn(road))
        }.filter { it.end > it.start }.sortedBy { it.start }
        val out = ArrayList<Hazard>()
        for (h in raw) {
            val last = out.lastOrNull()
            if (last != null && h.start <= last.end) out[out.lastIndex] = Hazard(last.start, maxOf(last.end, h.end)) else out += h
        }
        return out
    }

    private fun names(s: Step) = (s.ref.split(';') + s.road).map { it.trim().lowercase() }.filter { it.isNotEmpty() }

    /** De l'entrée à la sortie de la route où se trouve [at] : une zone ne déborde pas sur la suivante. */
    private fun sameRoad(route: Route, at: Double): ClosedFloatingPointRange<Double> {
        val i = route.steps.indexOfLast { it.along <= at }.coerceAtLeast(0)
        val mine = route.steps.getOrNull(i)?.let(::names).orEmpty()
        fun same(k: Int) = route.steps.getOrNull(k)?.let { s -> names(s).any { it in mine } } == true
        var a = i; while (same(a - 1)) a--
        var b = i + 1; while (same(b)) b++
        return (route.steps.getOrNull(a)?.along ?: 0.0).coerceAtMost(at)..(route.steps.getOrNull(b)?.along ?: route.length).coerceAtLeast(at)
    }

    /** Sans itinéraire : roule-t-on dans une zone, sur la route du radar et dans son sens ? */
    fun around(at: LatLon, heading: Double, roads: List<String>, radars: List<Radar>): Boolean = radars.any { r ->
        if ((r.at.lat - at.lat).absoluteValue > 0.15 || (r.at.lon - at.lon).absoluteValue > 0.22) return@any false
        if (r.heading != null && bearingGap(r.heading, heading) > 75) return@any false
        val d = distance(at, r.at)
        val here = r.roads.any { a -> roads.any { it.equals(a, ignoreCase = true) } }
        // Une route sans nom ne se reconnaît pas : il faut alors être tout près.
        if (!here && (r.roads.isNotEmpty() && roads.isNotEmpty() || d > 100)) return@any false
        if (r.section && r.from != null && r.to != null) return@any distance(at, r.from) + distance(at, r.to) < distance(r.from, r.to) * 1.15 + 200
        val len = zoneLength(r.limit); val ahead = d * cos(Math.toRadians(bearing(at, r.at) - heading))
        ahead < len * shift(r.id) && ahead > -len * (1 - shift(r.id)) && (d < 300 || ahead.absoluteValue > d * .5)
    }
}
