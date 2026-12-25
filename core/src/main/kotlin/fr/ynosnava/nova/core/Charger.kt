package fr.ynosnava.nova.core

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Les points de charge d'une station, du plus puissant au plus lent. [day] : le jour où la liste et ses prix
 * ont été relevés, AAAA-MM-JJ.
 */
data class Charger(val points: List<Points>, val card: Boolean, val always: Boolean, val day: String = "") {
    /** [low] et [high] : le prix du kWh sans abonnement, TTC ; null s'il n'est pas publié, 0 si c'est gratuit. */
    data class Points(val power: Double, val count: Int, private val plugs: Int, val low: Double? = null, val high: Double? = null, val fees: String = "") {
        val label: String get() = "${power.roundToInt()} kW"
        val plugNames: String get() = PLUGS.filter { (bit, _) -> plugs and bit != 0 }.joinToString(", ") { it.second }
        val price: String? get() = when {
            high == null -> null
            high == 0.0 -> "Gratuit"
            low != null && euros(low) != euros(high) -> "${euros(low)} à ${euros(high)} €"
            else -> "${euros(high)} €"
        }
    }
    val power: Double get() = points.first().power
    /** Ce que la carte montre : les points les plus rapides dont le prix est connu, sinon les plus rapides. La puissance ne se lit que dans la fiche. */
    val best: Points get() = points.firstOrNull { it.high != null } ?: points.first()
    val notes: String get() = listOfNotNull(if (card) "Carte bancaire" else null, if (always) "Jour et nuit" else null).joinToString(" · ")

    private companion object { val PLUGS = listOf(4 to "Combo CCS", 8 to "CHAdeMO", 2 to "Type 2", 1 to "Prise domestique", 16 to "Autre prise") }
}

/** « 0,39 », ou « 0,545 » quand le millième compte. */
private fun euros(v: Double): String = String.format(Locale.FRANCE, "%.3f", v).removeSuffix("0")

/** Les bornes ouvertes à tous, et leur prix quand l'exploitant le publie. */
object Chargers {
    /** Faite par outils/bornes.py : base nationale des IRVE et tarifs de Qualicharge. */
    const val URL = "https://raw.githubusercontent.com/YnosNava/Nova-Maps/bornes/bornes.json"
    /** Les puissances minimales proposées dans les réglages ; 0 : toutes. */
    val LEVELS = listOf(0, 22, 50, 150)
    /** Les seuils par défaut, au kWh, réglés sur les prix de fin décembre 2026. */
    val RANGE = PriceRange(0.40, 0.55)

    fun parse(text: String): List<Station> {
        fun num(e: Any?) = (e as? JsonPrimitive)?.doubleOrNull
        fun str(e: Any?) = (e as? JsonPrimitive)?.contentOrNull ?: ""
        val o = json.parseToJsonElement(text); val brands = o.arr("enseignes").map(::str); val fees = o.arr("frais").map(::str); val day = o.str("date") ?: ""
        return o.arr("bornes").mapIndexedNotNull { i, e ->
            val c = e as? JsonArray ?: return@mapIndexedNotNull null
            val at = LatLon(num(c.getOrNull(0)) ?: return@mapIndexedNotNull null, num(c.getOrNull(1)) ?: return@mapIndexedNotNull null)
            val points = (c.getOrNull(4) as? JsonArray).orEmpty().mapNotNull { p ->
                val k = p as? JsonArray ?: return@mapNotNull null
                fun price(n: Int) = num(k.getOrNull(n))?.takeIf { it >= 0 }?.div(1000)
                Charger.Points(num(k.getOrNull(0)) ?: return@mapNotNull null, num(k.getOrNull(1))?.toInt() ?: 1, num(k.getOrNull(2))?.toInt() ?: 0, price(3), price(4), fees.getOrNull(num(k.getOrNull(5))?.toInt() ?: -1) ?: "")
            }
            val opt = num(c.getOrNull(5))?.toInt() ?: 0
            if (points.isEmpty()) null
            else Station("e$i", str(c.getOrNull(3)), brands.getOrNull(num(c.getOrNull(2))?.toInt() ?: -1) ?: "Station de recharge", at, emptyMap(), charger = Charger(points, opt and 2 != 0, opt and 4 != 0, day))
        }
    }

    /** De loin, seulement les plus rapides : la carte serait noire de points. */
    private fun floor(zoom: Double) = when { zoom < 9 -> 150; zoom < 11 -> 50; else -> 0 }

    /** Quand le prix varie, la carte montre le plus haut : pas de mauvaise surprise en arrivant. */
    fun pins(all: List<Station>, least: Int, south: LatLon, north: LatLon, zoom: Double = 20.0): List<FuelPin> {
        val min = maxOf(least, floor(zoom))
        val seen = all.filter { it.charger!!.power >= min && it.at.lat in south.lat..north.lat && it.at.lon in south.lon..north.lon }
        val best = seen.mapNotNull { it.charger!!.best.high?.takeIf { v -> v > 0 } }.minOrNull()
        return seen.map {
            val p = it.charger!!.best
            FuelPin(it, null, p.high, when (p.high) { null -> "Prix ?"; 0.0 -> "Gratuit"; else -> euros(p.high) }, p.high == 0.0 || p.high != null && p.high == best)
        }
    }
}
