package fr.ynosnava.nova.core

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull

/** Un tronçon de ligne : « A », « 14 », « T3a »... [color] en « #rrggbb ». */
class Track(val label: String, val family: Family, val color: String, val points: List<LatLon>) {
    enum class Family { TRAIN, METRO, TRAM }
    val middle: LatLon get() = points[points.size / 2]
}

/** Le réseau ferré d'Île-de-France : métro, RER, Transilien, tramway. Données ouvertes d'Île-de-France Mobilités. */
object Rails {
    private const val DATA = "https://data.iledefrance-mobilites.fr/api/explore/v2.1/catalog/datasets/traces-du-reseau-ferre-idf/exports/geojson"
    val url = "$DATA?select=" + "geo_shape,mode,res_com,colourweb_hexa".enc() + "&where=" + "mode in (\"METRO\",\"RER\",\"TRAIN\",\"TRAMWAY\",\"CABLE\",\"NAVETTE\")".enc()
    private fun String.enc() = java.net.URLEncoder.encode(this, "UTF-8")

    fun parse(text: String): List<Track> = parse(json.parseToJsonElement(text))

    private fun parse(root: JsonElement): List<Track> = root.arr("features").flatMap { f ->
        val p = f.obj("properties"); val name = p.str("res_com") ?: return@flatMap emptyList()
        // Quelques bouts de TER sont rangés parmi les RER.
        if (name.startsWith("TER")) return@flatMap emptyList()
        val hex = p.str("colourweb_hexa")?.lowercase()?.takeIf { Regex("[0-9a-f]{6}").matches(it) } ?: return@flatMap emptyList()
        val family = when (p.str("mode")) { "RER", "TRAIN" -> Track.Family.TRAIN; "TRAMWAY" -> Track.Family.TRAM; else -> Track.Family.METRO }
        val g = f.obj("geometry"); val c = g.arr("coordinates")
        val lines = when (g.str("type")) { "LineString" -> listOf(c); "MultiLineString" -> c.map { it as JsonArray }; else -> emptyList() }
        lines.map { l -> l.mapNotNull(::point) }.filter { it.size > 1 }.map { Track(label(name), family, "#$hex", it) }
    }

    private fun point(e: JsonElement): LatLon? {
        val a = e as? JsonArray ?: return null
        return LatLon((a.getOrNull(1) as? JsonPrimitive)?.doubleOrNull ?: return null, (a.getOrNull(0) as? JsonPrimitive)?.doubleOrNull ?: return null)
    }

    /** « METRO 3bis » devient « 3bis », « TRAM 3a » devient « T3a ». */
    fun label(name: String): String = when {
        name.startsWith("TRAM ") -> "T" + name.removePrefix("TRAM ")
        name.startsWith("CABLE ") -> "C" + name.removePrefix("CABLE ")
        name.startsWith("FUNI") -> "Funiculaire"
        else -> name.removePrefix("METRO ").removePrefix("RER ").removePrefix("TRAIN ")
    }

    private fun parts(hex: String) = listOf(1, 3, 5).map { hex.substring(it, it + 2).toInt(16) }
    private fun light(hex: String) = parts(hex).let { (r, g, b) -> (.299 * r + .587 * g + .114 * b) / 255 }
    /** Texte sombre sur une couleur claire. */
    fun darkText(hex: String) = light(hex) > .58
    /** Les couleurs trop sombres se perdent sur la carte de nuit : on les éclaircit un peu. */
    fun onDark(hex: String): String {
        val l = light(hex); if (l >= .38) return hex
        val k = (.38 - l) / (1 - l)
        return "#" + parts(hex).joinToString("") { "%02x".format((it + (255 - it) * k).toInt()) }
    }

    fun lines(tracks: List<Track>, dark: Boolean): String = collection(tracks.map { t ->
        """{"type":"Feature","properties":{"color":"${if (dark) onDark(t.color) else t.color}","train":${t.family == Track.Family.TRAIN}},"geometry":{"type":"LineString","coordinates":[${t.points.joinToString(",", transform = ::xy)}]}}"""
    })

    /** Une pastille au milieu de chaque tronçon ; la carte n'en garde que ce qui tient. */
    fun badges(tracks: List<Track>): String = collection(tracks.map { t ->
        """{"type":"Feature","properties":{"icon":"ligne-${t.label}","rank":${t.family.ordinal}},"geometry":{"type":"Point","coordinates":${xy(t.middle)}}}"""
    })

    private fun collection(f: List<String>) = """{"type":"FeatureCollection","features":[${f.joinToString(",")}]}"""
    private fun xy(p: LatLon) = "[%.6f,%.6f]".format(java.util.Locale.US, p.lon, p.lat)
}
