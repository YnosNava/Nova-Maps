package fr.ynosnava.nova.core

import java.net.URLEncoder
import java.util.Locale

/** L'endroit d'une adresse écrite à la main. [sure] : elle répond en tout point à ce qui est écrit. */
class Located(val place: Place, val sure: Boolean)

/** Recherche de lieux : Photon (OpenStreetMap) et la Base Adresse Nationale (Géoplateforme). */
object Geocoder {
    private fun q(s: String) = URLEncoder.encode(s, "UTF-8")
    private fun near(p: LatLon?) = p?.let { String.format(Locale.US, "&lat=%.4f&lon=%.4f", it.lat, it.lon) } ?: ""

    fun photonUrl(text: String, near: LatLon?) = "https://photon.komoot.io/api/?q=${q(text)}&lang=fr&limit=8${near(near)}"
    fun banUrl(text: String, near: LatLon?) = "https://data.geopf.fr/geocodage/search?q=${q(text)}&autocomplete=1&limit=5${near(near)}"
    /** Recherche dans un cadre : tous les « Burger King » de l'écran, pas seulement les mieux classés. */
    fun areaUrl(text: String, south: LatLon, north: LatLon) = "https://photon.komoot.io/api/?q=${q(text)}&lang=fr&limit=50" +
        String.format(Locale.US, "&bbox=%.5f,%.5f,%.5f,%.5f&lat=%.4f&lon=%.4f", south.lon, south.lat, north.lon, north.lat, (south.lat + north.lat) / 2, (south.lon + north.lon) / 2)

    /** Un même commerce est parfois dessiné deux fois, en point et en bâtiment. */
    fun distinct(found: List<Place>): List<Place> {
        val out = ArrayList<Place>()
        for (p in found) if (out.none { distance(it.at, p.at) < 80 && it.name.equals(p.name, true) }) out += p
        return out
    }

    fun reverseUrl(p: LatLon) = String.format(Locale.US, "https://photon.komoot.io/reverse?lat=%.6f&lon=%.6f&lang=fr", p.lat, p.lon)

    fun parsePhoton(body: String): List<Place> = parse(body).arr("features").mapNotNull { f ->
        val p = f.obj("properties") ?: return@mapNotNull null
        val at = point(f) ?: return@mapNotNull null
        val street = listOfNotNull(p.str("housenumber"), p.str("street")).joinToString(" ")
        val city = listOfNotNull(p.str("postcode"), p.str("city") ?: p.str("county")).joinToString(" ")
        val name = p.str("name") ?: street.ifBlank { city }
        if (name.isBlank()) return@mapNotNull null
        val country = p.str("country")?.takeIf { p.str("countrycode") != "FR" }
        Place(name, listOfNotNull(street.takeIf { it != name }, city.takeIf { it != name }, country).filter { it.isNotBlank() }.joinToString(", "), at)
    }

    fun parseBan(body: String): List<Place> = parse(body).arr("features").mapNotNull { f ->
        val p = f.obj("properties") ?: return@mapNotNull null
        if ((p.num("score") ?: 0.0) < 0.5) return@mapNotNull null
        Place(p.str("name") ?: return@mapNotNull null, listOfNotNull(p.str("postcode"), p.str("city")).joinToString(" "), point(f) ?: return@mapNotNull null)
    }

    fun addressUrl(text: String, near: LatLon?) = "https://data.geopf.fr/geocodage/search?q=${q(text)}&autocomplete=0&limit=5${near(near)}"
    private fun plain(s: String) = java.text.Normalizer.normalize(s.lowercase(), java.text.Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "").replace(Regex("[^a-z0-9]+"), " ").trim()

    /** L'adresse écrite, si la base nationale la reconnaît sans doute possible : le bon numéro, et une ville nommée. « 12 rue de la Gare » existe partout. */
    fun exact(text: String, ban: String): Place? {
        val p = parse(ban).arr("features").firstOrNull().obj("properties") ?: return null
        val said = " ${plain(text)} "
        val town = listOfNotNull(p.str("postcode"), p.str("city")).any { " ${plain(it)} " in said }
        val numbered = text.trim().first().isDigit()
        return if ((p.num("score") ?: 0.0) >= .8 && town && (!numbered || p.str("housenumber") != null)) parseBan(ban).firstOrNull() else null
    }

    private fun point(f: kotlinx.serialization.json.JsonElement): LatLon? {
        val c = f.obj("geometry").arr("coordinates")
        return LatLon(c.getOrNull(1)?.text?.toDoubleOrNull() ?: return null, c.getOrNull(0)?.text?.toDoubleOrNull() ?: return null)
    }

    /** Un chiffre dans la recherche annonce une adresse : la base nationale passe alors devant. */
    fun merge(text: String, photon: List<Place>, ban: List<Place>): List<Place> {
        val all = if (text.any { it.isDigit() }) ban + photon else photon + ban
        val out = ArrayList<Place>()
        for (p in all) {
            // Une gare compte dix entrées dans OpenStreetMap ; une seule suffit.
            val twin = out.any { val d = distance(it.at, p.at); (d < 700 && it.name.equals(p.name, true)) || (d < 60 && it.detail == p.detail) }
            if (!twin) out += p
        }
        return out.take(10)
    }
}
