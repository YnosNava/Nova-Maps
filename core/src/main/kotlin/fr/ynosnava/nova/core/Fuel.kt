package fr.ynosnava.nova.core

import kotlinx.serialization.json.JsonArray
import java.net.URLEncoder
import java.time.LocalDate
import java.util.Locale

/** Bon marché sous [green], cher à partir de [red], ordinaire entre les deux. En euros le litre. */
data class PriceRange(val green: Double, val red: Double) {
    fun level(price: Double): PriceLevel = when { price < green -> PriceLevel.LOW; price >= red -> PriceLevel.HIGH; else -> PriceLevel.MID }
}

enum class PriceLevel { LOW, MID, HIGH }

/** [range] : les seuils par défaut, réglés sur les prix français de fin décembre 2026. */
enum class Fuel(val label: String, val field: String, val official: String, val range: PriceRange) {
    E10("SP95-E10", "e10", "E10", PriceRange(1.85, 1.95)), SP98("SP98", "sp98", "SP98", PriceRange(1.95, 2.05)), SP95("SP95", "sp95", "SP95", PriceRange(1.92, 2.00)),
    GAZOLE("Gazole", "gazole", "Gazole", PriceRange(1.87, 2.00)), GPL("GPL", "gplc", "GPLc", PriceRange(1.00, 1.10)), E85("E85", "e85", "E85", PriceRange(0.84, 0.92));

    companion object {
        /** « 1,05 » ou « 1.05 » ; null si ce n'est pas un prix au litre plausible. */
        fun parsePrice(s: String): Double? = s.trim().removeSuffix("€").trim().replace(',', '.').toDoubleOrNull()?.takeIf { it in 0.1..9.0 }
    }
}

data class Station(
    val id: String, val address: String, val city: String, val at: LatLon,
    val prices: Map<Fuel, Double>,
    /** Le jour où chaque prix a été déclaré, AAAA-MM-JJ. */
    val updated: Map<Fuel, String> = emptyMap(),
    /** Vendus ici, mais la cuve est déclarée vide. L'État retire alors le prix. */
    val out: Set<Fuel> = emptySet(),
    /** Le jour où la rupture a commencé, AAAA-MM-JJ. */
    val outSince: Map<Fuel, String> = emptyMap(),
    /** Une station de recharge électrique ; [city] est alors son enseigne, et tout le reste est vide. */
    val charger: Charger? = null,
) {
    fun price(f: Fuel): String? = prices[f]?.let { String.format(Locale.FRANCE, "%.3f", it) }
}

/** Ce que la carte montre d'une station : un seul carburant, le premier voulu qu'elle vend. [price] est null en cas de rupture, [fuel] pour une borne électrique. */
data class FuelPin(val station: Station, val fuel: Fuel?, val price: Double?, val label: String, val cheapest: Boolean)

/** Prix à la pompe, publiés par l'État (data.economie.gouv.fr). */
object Fuels {
    private const val URL = "https://data.economie.gouv.fr/api/explore/v2.1/catalog/datasets/prix-des-carburants-en-france-flux-instantane-v2/exports/json"

    /** Toute la France d'un coup : on voit les prix de loin, sans rien redemander à chaque geste. */
    val url: String = "$URL?select=" + URLEncoder.encode("id,adresse,ville,geom,carburants_rupture_temporaire," + Fuel.entries.joinToString(",") { "${it.field}_prix,${it.field}_maj,${it.field}_rupture_debut" }, "UTF-8")

    fun stations(body: String): List<Station> = (json.parseToJsonElement(body) as? JsonArray).orEmpty().mapNotNull { r ->
        val g = r.obj("geom") ?: return@mapNotNull null
        val out = r.str("carburants_rupture_temporaire") ?: r.arr("carburants_rupture_temporaire").joinToString(";") { it.text ?: "" }
        Station(
            r.str("id") ?: "", r.str("adresse") ?: "", r.str("ville") ?: "",
            LatLon(g.num("lat") ?: return@mapNotNull null, g.num("lon") ?: return@mapNotNull null),
            Fuel.entries.mapNotNull { f -> r.num("${f.field}_prix")?.let { f to it } }.toMap(),
            Fuel.entries.mapNotNull { f -> r.str("${f.field}_maj")?.take(10)?.let { f to it } }.toMap(),
            Fuel.entries.filter { it.official in out.split(';', ',').map(String::trim) }.toSet(),
            Fuel.entries.mapNotNull { f -> r.str("${f.field}_rupture_debut")?.take(10)?.let { f to it } }.toMap(),
        )
    }

    /** Le GPL d'abord : qui le coche avec l'essence roule en bicarburation et le préfère. */
    private val order = listOf(Fuel.GPL, Fuel.E85, Fuel.E10, Fuel.SP95, Fuel.SP98, Fuel.GAZOLE)

    /** Les stations de la zone [south]–[north], la moins chère de chaque carburant mise en avant. */
    fun pins(stations: List<Station>, wanted: Set<Fuel>, south: LatLon, north: LatLon, today: LocalDate = LocalDate.now()): List<FuelPin> {
        val fuels = order.filter { it in wanted }
        // Une cuve vide depuis plus d'un an ne sera sans doute jamais remplie.
        val gone = today.minusYears(1).toString()
        val seen = stations.filter { it.at.lat in south.lat..north.lat && it.at.lon in south.lon..north.lon }
            .mapNotNull { s -> fuels.firstOrNull { it in s.prices || it in s.out && (s.outSince[it] ?: "9") >= gone }?.let { s to it } }
        // Un prix d'il y a plus d'un mois peut être oublié : il s'affiche, mais ne gagne jamais.
        val fresh = today.minusDays(31).toString()
        val best = seen.filter { (s, f) -> f in s.prices && (s.updated[f] ?: "") >= fresh }.groupBy({ it.second }, { it.first.prices.getValue(it.second) }).mapValues { it.value.min() }
        return seen.map { (s, f) ->
            val p = s.prices[f]
            FuelPin(s, f, p, s.price(f) ?: "Rupture", p != null && p == best[f] && (s.updated[f] ?: "") >= fresh)
        }
    }
}
