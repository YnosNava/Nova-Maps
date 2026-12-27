package fr.ynosnava.nova.core

import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Le trafic habituel, selon le jour, l'heure et l'endroit. Une statistique, pas une mesure en direct :
 * ni accident, ni travaux, ni grands départs.
 *
 * La forme des journées vient des comptages permanents de la Ville de Paris (débit et occupation, heure par heure,
 * de novembre 2025 à décembre 2026) ; l'ampleur dans chaque ville, du taux de congestion publié par TomTom pour 2025.
 */
object Traffic {
    /** Ralentissement en %, lundi à dimanche, heure par heure. Voies rapides urbaines, puis rues. */
    private val FAST = table("0 0 0 0 1 4 9 19 55 84 74 45 39 39 38 39 53 74 90 80 48 13 5 7 3 0 1 5 9 9 11 20 56 90 83 56 45 45 47 48 64 87 106 96 65 22 7 7 7 4 3 6 11 12 12 20 56 84 75 53 43 49 53 56 71 93 111 103 72 28 9 9 8 3 2 5 9 9 11 19 57 83 76 57 47 50 53 56 71 94 109 105 73 29 9 9 7 2 0 1 5 7 9 19 48 55 45 40 50 61 58 60 78 93 100 91 68 35 15 6 5 2 0 0 0 0 2 4 7 8 12 19 27 33 32 36 47 49 49 53 55 34 12 7 8 6 0 0 0 0 0 0 0 0 1 6 13 24 21 27 37 42 49 53 43 23 10 4")
    private val STREET = table("4 5 9 15 20 10 0 2 27 54 58 55 54 51 44 45 52 59 61 50 36 14 8 9 8 7 9 12 16 6 0 4 31 63 68 70 71 67 57 59 67 73 76 67 51 24 11 15 17 10 10 13 16 8 0 4 30 57 61 65 70 66 59 61 67 75 80 72 57 29 14 19 23 16 15 17 17 9 0 4 30 60 71 75 73 71 62 63 70 79 85 76 62 35 18 20 23 14 13 13 11 4 0 4 25 45 52 60 66 66 55 57 68 73 72 68 58 40 27 23 26 21 18 21 15 8 3 2 2 1 9 19 29 34 30 37 46 51 53 56 57 46 32 25 28 27 22 24 19 13 3 0 0 0 2 11 20 28 27 32 43 49 53 52 40 21 10 7")

    /** Le serveur d'itinéraires compte déjà une circulation moyenne en ville ; on l'ôte avant d'ajouter la nôtre. */
    private const val USUAL = .42
    /** Hors des grandes villes, il reste un soupçon de trafic. */
    private const val COUNTRY = .06

    /** Jusqu'à [near] km du centre, le trafic de la ville ; il s'éteint à [far] km. */
    private class City(val at: LatLon, val weight: Double, val near: Double, val far: Double)
    private val CITIES = "Paris 48.857 2.345 100 14 45|Lyon 45.758 4.840 118 8 22|Bordeaux 44.840 -0.580 109 8 20|Montpellier 43.610 3.876 104 6 15|Marseille 43.300 5.400 99 8 22|Clermont-Ferrand 45.780 3.090 97 5 13|Rouen 49.440 1.095 93 6 16|Nancy 48.690 6.180 92 5 13|Strasbourg 48.575 7.750 92 6 15|Nantes 47.218 -1.555 92 8 18|Le Mans 48.005 0.198 92 5 12|Grenoble 45.185 5.725 91 6 16|Brest 48.390 -4.490 90 5 12|Bayonne 43.490 -1.480 89 5 14|Nice 43.705 7.255 87 7 20|Avignon 43.945 4.810 87 5 13|Dijon 47.322 5.040 86 5 12|Orléans 47.902 1.905 86 5 13|Tours 47.390 0.690 86 5 13|Rennes 48.112 -1.680 86 6 14|Le Havre 49.495 0.115 83 5 12|Lille 50.633 3.060 83 8 20|Toulouse 43.604 1.444 82 8 20|Reims 49.255 4.030 81 5 12|Toulon 43.125 5.930 79 6 16|Metz 49.120 6.175 78 5 13|Saint-Étienne 45.440 4.390 73 5 12|Angers 47.470 -0.555 69 5 12|Lens 50.430 2.830 60 6 14"
        .split('|').map { l -> val c = l.split(' ').takeLast(5).map(String::toDouble); City(LatLon(c[0], c[1]), c[2] / 100, c[3], c[4]) }

    private fun table(s: String) = s.split(' ').map { it.toDouble() / 100 }.toDoubleArray()

    internal fun weight(p: LatLon): Double {
        var best = COUNTRY
        for (c in CITIES) {
            val north = (p.lat - c.at.lat) * 111.2
            if (north > c.far || north < -c.far) continue
            val d = hypot(north, (p.lon - c.at.lon) * 111.2 * cos(Math.toRadians(p.lat)))
            if (d < c.far) best = maxOf(best, c.weight * min(1.0, (c.far - d) / (c.far - c.near)))
        }
        return best
    }

    /** Un petit bout de route : son étape, sa durée d'origine, le poids de la ville, voie rapide ou rue. */
    private class Bit(val step: Int, val time: Double, val weight: Double, val fast: Boolean)

    /** Un trajet prêt à être chronométré à n'importe quelle heure. */
    class Plan(val route: Route) {
        private val base = route.base ?: route.steps.map { it.duration }
        private val bits = ArrayList<Bit>()

        init {
            val path = route.path
            route.steps.forEachIndexed { i, s ->
                val end = route.steps.getOrNull(i + 1)?.along ?: path.length
                val span = end - s.along
                val ferry = s.turn == Turn.FERRY
                val n = maxOf(1, (span / 250).toInt())
                val rapid = s.road.contains("périphérique", true) || s.ref.matches(Regex("A ?\\d.*"))
                for (k in 0 until n) {
                    val at = s.along + span * (k + .5) / n
                    bits += Bit(i, base[i] / n, if (ferry || route.mode != TravelMode.CAR) 0.0 else weight(path.pointAt(at)), rapid || route.limitAt(at) >= 70)
                }
            }
        }

        /** Le même trajet, parti à [start]. Chaque bout est compté à l'heure où l'on y passe. */
        fun at(start: Instant, zone: ZoneId = ZoneId.systemDefault()): Route {
            val z = start.atZone(zone)
            val midnight = z.toLocalDate()
            val first = z.toLocalTime().toSecondOfDay()
            val durations = DoubleArray(base.size)
            var t = 0.0; var calm = 0.0; var margin = 0.0
            for (b in bits) {
                val slow = b.weight * slowdown(if (b.fast) FAST else STREET, midnight, first + t)
                val quiet = if (b.fast) b.time else b.time / (1 + USUAL * b.weight)
                val spent = quiet * (1 + slow)
                durations[b.step] += spent
                t += spent; calm += quiet; margin += spent * (.05 + .18 * slow)
            }
            return route.copy(steps = route.steps.mapIndexed { i, s -> s.copy(duration = durations[i]) }, duration = t, base = base, jam = t - calm, margin = margin, start = start.toEpochMilli())
        }

        /** Le même trajet, pour arriver à [end]. */
        fun until(end: Instant, zone: ZoneId = ZoneId.systemDefault()): Route {
            var r = at(end.minusSeconds(route.duration.toLong()), zone)
            repeat(4) { r = at(end.minusSeconds(r.duration.toLong()), zone) }
            return r
        }
    }

    fun at(route: Route, start: Instant, zone: ZoneId = ZoneId.systemDefault()): Route = Plan(route).at(start, zone)

    /** Le ralentissement à cet instant, entre deux heures voisines. */
    private fun slowdown(table: DoubleArray, day: LocalDate, second: Double): Double {
        val h = second / 3600 - .5
        val a = Math.floor(h).toInt()
        val k = h - a
        return hour(table, day, a) * (1 - k) + hour(table, day, a + 1) * k
    }

    private fun hour(table: DoubleArray, day: LocalDate, h: Int): Double {
        val d = day.plusDays(Math.floorDiv(h, 24).toLong())
        return table[(if (isHoliday(d)) 6 else d.dayOfWeek.value - DayOfWeek.MONDAY.value) * 24 + Math.floorMod(h, 24)]
    }

    /** Les jours fériés de France : on y roule comme un dimanche. */
    fun isHoliday(d: LocalDate): Boolean {
        if (d.monthValue * 100 + d.dayOfMonth in FIXED) return true
        val after = d.toEpochDay() - easter(d.year).toEpochDay()
        return after == 1L || after == 39L || after == 50L
    }
    private val FIXED = setOf(101, 501, 508, 714, 815, 1101, 1111, 1225)

    private fun easter(y: Int): LocalDate {
        val a = y % 19; val b = y / 100; val c = y % 100
        val h = (19 * a + b - b / 4 - (b - (b + 8) / 25 + 1) / 3 + 15) % 30
        val l = (32 + 2 * (b % 4) + 2 * (c / 4) - h - c % 4) % 7
        val m = (a + 11 * h + 22 * l) / 451
        val n = h + l - 7 * m + 114
        return LocalDate.of(y, n / 31, n % 31 + 1)
    }

    /** « ± 4 min » : dans quatre trajets sur cinq, environ, on tombe entre les deux. */
    fun formatMargin(seconds: Double): String {
        val m = maxOf(1, (seconds / 60).roundToInt())
        return "± ${if (m < 10) m else (m / 5.0).roundToInt() * 5} min"
    }
}
