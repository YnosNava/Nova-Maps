package fr.ynosnava.nova.core

import java.net.URLEncoder
import java.util.Locale

enum class Fuel(val label: String, val field: String) {
    E10("SP95-E10", "e10_prix"), SP98("SP98", "sp98_prix"), SP95("SP95", "sp95_prix"),
    GAZOLE("Gazole", "gazole_prix"), GPL("GPL", "gplc_prix"), E85("E85", "e85_prix"),
}

data class Station(val id: String, val address: String, val city: String, val at: LatLon, val prices: Map<Fuel, Double>) {
    fun price(f: Fuel): String? = prices[f]?.let { String.format(Locale.FRANCE, "%.3f €", it) }
}

/** Prix à la pompe, publiés par l'État (data.economie.gouv.fr). */
object Fuels {
    private const val URL = "https://data.economie.gouv.fr/api/explore/v2.1/catalog/datasets/prix-des-carburants-en-france-flux-instantane-v2/records"

    fun url(around: LatLon, radiusKm: Int, fuel: Fuel): String {
        val where = String.format(Locale.US, "within_distance(geom, geom'POINT(%.5f %.5f)', %dkm) AND %s IS NOT NULL", around.lon, around.lat, radiusKm, fuel.field)
        val select = "id,adresse,ville,geom," + Fuel.entries.joinToString(",") { it.field }
        return "$URL?limit=100&select=${URLEncoder.encode(select, "UTF-8")}&where=${URLEncoder.encode(where, "UTF-8")}&order_by=${fuel.field}"
    }

    fun stations(body: String): List<Station> = parse(body).arr("results").mapNotNull { r ->
        val g = r.obj("geom") ?: return@mapNotNull null
        Station(
            r.str("id") ?: "", r.str("adresse") ?: "", r.str("ville") ?: "",
            LatLon(g.num("lat") ?: return@mapNotNull null, g.num("lon") ?: return@mapNotNull null),
            Fuel.entries.mapNotNull { f -> r.num(f.field)?.let { f to it } }.toMap(),
        )
    }
}
