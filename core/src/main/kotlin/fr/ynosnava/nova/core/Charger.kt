package fr.ynosnava.nova.core

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlin.math.roundToInt

/** Les points de charge d'une station, du plus puissant au plus lent. */
data class Charger(val points: List<Points>, val free: Boolean, val card: Boolean, val always: Boolean) {
    data class Points(val power: Double, val count: Int, private val plugs: Int) {
        val label: String get() = "${power.roundToInt()} kW"
        val plugNames: String get() = PLUGS.filter { (bit, _) -> plugs and bit != 0 }.joinToString(", ") { it.second }
    }
    val power: Double get() = points.first().power
    val notes: String get() = listOfNotNull(if (free) "Déclarée gratuite" else null, if (card) "Carte bancaire" else null, if (always) "Jour et nuit" else null).joinToString(" · ")

    private companion object { val PLUGS = listOf(4 to "Combo CCS", 8 to "CHAdeMO", 2 to "Type 2", 1 to "Prise domestique", 16 to "Autre prise") }
}

/** Les bornes ouvertes à tous. La base nationale ne donne ni prix fiable, ni disponibilité. */
object Chargers {
    /** Faite par outils/bornes.py, d'après la base nationale des IRVE. */
    const val URL = "https://raw.githubusercontent.com/YnosNava/Nova-Maps/main/donnees/bornes.json"
    /** Les puissances minimales proposées dans les réglages ; 0 : toutes. */
    val LEVELS = listOf(0, 22, 50, 150)

    fun parse(text: String): List<Station> {
        fun num(e: Any?) = (e as? JsonPrimitive)?.doubleOrNull
        fun str(e: Any?) = (e as? JsonPrimitive)?.contentOrNull ?: ""
        val o = json.parseToJsonElement(text); val brands = o.arr("enseignes").map(::str)
        return o.arr("bornes").mapIndexedNotNull { i, e ->
            val c = e as? JsonArray ?: return@mapIndexedNotNull null
            val at = LatLon(num(c.getOrNull(0)) ?: return@mapIndexedNotNull null, num(c.getOrNull(1)) ?: return@mapIndexedNotNull null)
            val points = (c.getOrNull(4) as? JsonArray).orEmpty().mapNotNull { p -> (p as? JsonArray)?.let { Charger.Points(num(it.getOrNull(0)) ?: return@let null, num(it.getOrNull(1))?.toInt() ?: 1, num(it.getOrNull(2))?.toInt() ?: 0) } }
            val opt = num(c.getOrNull(5))?.toInt() ?: 0
            if (points.isEmpty()) null
            else Station("e$i", str(c.getOrNull(3)), brands.getOrNull(num(c.getOrNull(2))?.toInt() ?: -1) ?: "Station de recharge", at, emptyMap(), charger = Charger(points, opt and 1 != 0, opt and 2 != 0, opt and 4 != 0))
        }
    }

    /** De loin, seulement les plus rapides : la carte serait noire de points. */
    private fun floor(zoom: Double) = when { zoom < 9 -> 150; zoom < 11 -> 50; else -> 0 }

    fun pins(all: List<Station>, least: Int, south: LatLon, north: LatLon, zoom: Double = 20.0): List<FuelPin> {
        val min = maxOf(least, floor(zoom))
        return all.filter { it.charger!!.power >= min && it.at.lat in south.lat..north.lat && it.at.lon in south.lon..north.lon }
            .map { FuelPin(it, null, null, it.charger!!.points.first().label, false) }
    }
}
