package fr.ynosnava.nova.core

/** L'ordre des étapes d'un trajet. */
object Stops {
    /** Au-delà, le serveur d'itinéraires peine et l'écran aussi. */
    const val MAX = 8

    /** La place qui rallonge le moins le trajet, entre le départ [points].first et l'arrivée [points].last. */
    fun bestIndex(points: List<LatLon>, p: LatLon): Int =
        (1 until points.size).minByOrNull { i -> distance(points[i - 1], p) + distance(p, points[i]) - distance(points[i - 1], points[i]) } ?: points.size

    fun <T> move(list: List<T>, from: Int, to: Int): List<T> = list.toMutableList().apply { add(to, removeAt(from)) }

    fun crow(points: List<LatLon>): Double = points.zipWithNext { a, b -> distance(a, b) }.sum()
}
