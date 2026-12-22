package fr.ynosnava.nova.core

import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

data class LatLon(val lat: Double, val lon: Double)

private const val EARTH = 6_371_008.8
private fun Double.rad() = this * PI / 180
private fun Double.deg() = this * 180 / PI

fun distance(a: LatLon, b: LatLon): Double {
    val dLat = (b.lat - a.lat).rad()
    val dLon = (b.lon - a.lon).rad()
    val h = sin(dLat / 2).let { it * it } + cos(a.lat.rad()) * cos(b.lat.rad()) * sin(dLon / 2).let { it * it }
    return 2 * EARTH * asin(min(1.0, sqrt(h)))
}

/** Cap en degrés, 0 = nord, sens horaire. */
fun bearing(a: LatLon, b: LatLon): Double {
    val dLon = (b.lon - a.lon).rad()
    val y = sin(dLon) * cos(b.lat.rad())
    val x = cos(a.lat.rad()) * sin(b.lat.rad()) - sin(a.lat.rad()) * cos(b.lat.rad()) * cos(dLon)
    return (atan2(y, x).deg() + 360) % 360
}

/** Écart absolu entre deux caps, de 0 à 180. */
fun bearingGap(a: Double, b: Double): Double {
    val d = ((a - b) % 360 + 360) % 360
    return if (d > 180) 360 - d else d
}

fun offset(p: LatLon, meters: Double, bearingDeg: Double): LatLon {
    val north = meters * cos(bearingDeg.rad())
    val east = meters * sin(bearingDeg.rad())
    return LatLon(p.lat + (north / EARTH).deg(), p.lon + (east / (EARTH * cos(p.lat.rad()))).deg())
}

fun decodePolyline(encoded: String, precision: Int = 6): List<LatLon> {
    val factor = generateSequence(1.0) { it * 10 }.elementAt(precision)
    val out = ArrayList<LatLon>(encoded.length / 4)
    var i = 0
    var lat = 0L
    var lon = 0L
    fun next(): Long {
        var shift = 0
        var result = 0L
        while (true) {
            val b = encoded[i++].code - 63
            result = result or ((b and 0x1f).toLong() shl shift)
            shift += 5
            if (b < 0x20) break
        }
        return if (result and 1L != 0L) (result shr 1).inv() else result shr 1
    }
    while (i < encoded.length) {
        lat += next()
        lon += next()
        out += LatLon(lat / factor, lon / factor)
    }
    return out
}

/** Projection d'un point sur un tracé. */
data class Projection(val point: LatLon, val segment: Int, val along: Double, val offset: Double)

/** Un tracé et ses distances cumulées : tout le guidage se mesure le long de lui. */
class Path(val points: List<LatLon>) {
    val cumulative = DoubleArray(points.size).also {
        for (i in 1 until points.size) it[i] = it[i - 1] + distance(points[i - 1], points[i])
    }
    val length: Double get() = cumulative.lastOrNull() ?: 0.0

    /** Cherche le point du tracé le plus proche de [p], entre [from] et [to] mètres. */
    fun project(p: LatLon, from: Double = 0.0, to: Double = Double.MAX_VALUE): Projection? {
        if (points.size < 2) return null
        var best: Projection? = null
        val kLat = EARTH * PI / 180
        val kLon = kLat * cos(p.lat.rad())
        var i = if (from <= 0) 0 else segmentAt(from)
        while (i < points.size - 1 && cumulative[i] <= to) {
            val a = points[i]
            val b = points[i + 1]
            val ax = (a.lon - p.lon) * kLon
            val ay = (a.lat - p.lat) * kLat
            val dx = (b.lon - a.lon) * kLon
            val dy = (b.lat - a.lat) * kLat
            val len2 = dx * dx + dy * dy
            val t = if (len2 == 0.0) 0.0 else (-(ax * dx + ay * dy) / len2).coerceIn(0.0, 1.0)
            val off = hypot(ax + t * dx, ay + t * dy)
            if (best == null || off < best.offset) {
                val point = LatLon(a.lat + (b.lat - a.lat) * t, a.lon + (b.lon - a.lon) * t)
                best = Projection(point, i, cumulative[i] + (cumulative[i + 1] - cumulative[i]) * t, off)
            }
            i++
        }
        return best
    }

    /** Indice du segment qui contient la distance [along]. */
    fun segmentAt(along: Double): Int {
        val k = cumulative.binarySearch(along)
        val i = if (k >= 0) k else -k - 2
        return i.coerceIn(0, maxOf(0, points.size - 2))
    }

    fun pointAt(along: Double): LatLon {
        if (points.size < 2) return points.first()
        val i = segmentAt(along)
        val len = cumulative[i + 1] - cumulative[i]
        val t = if (len == 0.0) 0.0 else ((along - cumulative[i]) / len).coerceIn(0.0, 1.0)
        val a = points[i]
        val b = points[i + 1]
        return LatLon(a.lat + (b.lat - a.lat) * t, a.lon + (b.lon - a.lon) * t)
    }

    /** Cap du tracé à [along], lissé sur quelques mètres pour ne pas trembler. */
    fun bearingAt(along: Double): Double =
        bearing(pointAt((along - 4).coerceAtLeast(0.0)), pointAt((along + 8).coerceAtMost(length)))

    fun slice(from: Double, to: Double): List<LatLon> {
        if (points.size < 2 || to <= from) return emptyList()
        val a = from.coerceIn(0.0, length)
        val b = to.coerceIn(0.0, length)
        val inner = points.indices.filter { cumulative[it] > a && cumulative[it] < b }.map { points[it] }
        return listOf(pointAt(a)) + inner + pointAt(b)
    }
}
