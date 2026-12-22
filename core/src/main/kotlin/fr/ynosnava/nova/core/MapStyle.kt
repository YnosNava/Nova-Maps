package fr.ynosnava.nova.core

import kotlinx.serialization.json.JsonArrayBuilder
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/** La carte aux couleurs de YnosNava, dessinée sur les tuiles libres d'OpenFreeMap. */
object MapStyle {
    private class Palette(
        val land: String, val park: String, val built: String, val water: String, val building: String,
        val casing: String, val minor: String, val secondary: String, val primary: String, val motorway: String,
        val path: String, val rail: String, val text: String, val muted: String, val halo: String, val waterText: String, val border: String,
    )

    private val NIGHT = Palette(
        land = "#0d0f17", park = "#0f1b1a", built = "#10131d", water = "#0a2230", building = "#161a27",
        casing = "#07080d", minor = "#262b3c", secondary = "#343b52", primary = "#46506e", motorway = "#5f6d95",
        path = "#2f3a4a", rail = "#2a2f42", text = "#eef0f6", muted = "#a3a8bf", halo = "#090a10", waterText = "#4f9fb8", border = "#454863",
    )
    private val DAY = Palette(
        land = "#f3f5f8", park = "#d9ecdc", built = "#eceff4", water = "#a9d8e8", building = "#e0e4ec",
        casing = "#c3c9d6", minor = "#ffffff", secondary = "#ffffff", primary = "#fdeeb8", motorway = "#f9c66b",
        path = "#c2cad6", rail = "#c8cdd8", text = "#12141f", muted = "#4b5066", halo = "#ffffff", waterText = "#1f6f87", border = "#9aa0b5",
    )

    /** Photos aériennes de l'IGN, libres et sans clé. Elles couvrent la France. */
    private const val PHOTO = "https://data.geopf.fr/wmts?SERVICE=WMTS&REQUEST=GetTile&VERSION=1.0.0&LAYER=ORTHOIMAGERY.ORTHOPHOTOS&STYLE=normal&FORMAT=image/jpeg&TILEMATRIXSET=PM&TILEMATRIX={z}&TILEROW={y}&TILECOL={x}"

    fun json(night: Boolean, satellite: Boolean = false): String {
        // Sur une photo, seuls des noms clairs au contour sombre se lisent partout.
        val c = if (night || satellite) NIGHT else DAY
        return buildJsonObject {
            put("version", 8)
            put("name", "nova")
            put("glyphs", "https://tiles.openfreemap.org/fonts/{fontstack}/{range}.pbf")
            putJsonObject("sources") {
                putJsonObject("osm") { put("type", "vector"); put("url", "https://tiles.openfreemap.org/planet") }
                if (satellite) putJsonObject("photo") { put("type", "raster"); put("tileSize", 256); put("maxzoom", 19); putJsonArray("tiles") { add(PHOTO) } }
            }
            putJsonArray("layers") {
                addJsonObject { put("id", "background"); put("type", "background"); putJsonObject("paint") { put("background-color", c.land) } }
                if (satellite) {
                    addJsonObject { put("id", "photo"); put("type", "raster"); put("source", "photo") }
                    // Les routes en voile léger : on voit la photo dessous.
                    for ((id, classes, width) in listOf(
                        Triple("minor", listOf("minor", "service"), zoom(13 to 0.4, 14 to 1.6, 18 to 10.0)),
                        Triple("tertiary", listOf("tertiary", "secondary"), zoom(8 to 0.4, 12 to 1.4, 14 to 3.0, 18 to 14.0)),
                        Triple("primary", listOf("primary", "trunk"), zoom(6 to 0.4, 10 to 1.4, 14 to 4.0, 18 to 18.0)),
                        Triple("motorway", listOf("motorway"), zoom(5 to 0.6, 10 to 2.0, 14 to 5.0, 18 to 20.0)),
                    )) line(id, "transportation", if (id == "motorway") "#9cc3ff" else "#ffffff", isIn("class", *classes.toTypedArray()), width, if (id == "minor") 13.0 else null, opacity = if (id == "minor") .22 else .38)
                } else {
                    fill("built", "landuse", c.built, isIn("class", "residential", "commercial", "industrial", "retail"))
                    fill("wood", "landcover", c.park, isIn("class", "wood", "grass"))
                    fill("park", "park", c.park, null)
                    fill("water", "water", c.water, null)
                    line("waterway", "waterway", c.water, null, zoom(8 to 0.6, 14 to 3.0))
                    fill("building", "building", c.building, null, 14.0)
                    line("rail", "transportation", c.rail, isIn("class", "rail", "transit"), zoom(10 to 0.6, 16 to 2.4), 10.0)
                    line("ferry", "transportation", c.waterText, isIn("class", "ferry"), zoom(8 to 0.8, 14 to 1.6), dash = true)
                    line("path", "transportation", c.path, isIn("class", "path", "track", "pedestrian"), zoom(14 to 0.8, 18 to 4.0), 13.5, dash = true)
                    road("minor", c.casing, c.minor, listOf("minor", "service"), zoom(12 to 0.4, 14 to 2.2, 18 to 16.0), 12.0)
                    road("tertiary", c.casing, c.secondary, listOf("tertiary", "secondary"), zoom(8 to 0.4, 12 to 1.8, 14 to 4.0, 18 to 22.0), 8.0)
                    road("primary", c.casing, c.primary, listOf("primary", "trunk"), zoom(6 to 0.4, 10 to 1.8, 14 to 5.5, 18 to 26.0), 6.0)
                    road("motorway", c.casing, c.motorway, listOf("motorway"), zoom(5 to 0.6, 10 to 2.6, 14 to 7.0, 18 to 30.0), 5.0)
                }
                line("border", "boundary", c.border, buildJsonArray { add("<="); addGet("admin_level"); add(4) }, zoom(4 to 0.6, 12 to 1.4), dash = true)
                addJsonObject {
                    put("id", "road-name"); put("type", "symbol"); put("source", "osm"); put("source-layer", "transportation_name"); put("minzoom", 13)
                    putJsonObject("layout") {
                        put("symbol-placement", "line"); put("text-field", name()); font("Noto Sans Regular"); put("text-size", zoom(13 to 11.0, 18 to 16.0))
                    }
                    textPaint(c.muted, c.halo)
                }
                for ((id, pattern) in listOf("a" to "A", "n" to "N", "d" to "D")) addJsonObject {
                    put("id", "shield-$id"); put("type", "symbol"); put("source", "osm"); put("source-layer", "transportation_name")
                    put("minzoom", if (id == "a") 7 else if (id == "n") 9 else 11)
                    put("filter", buildJsonArray { add("=="); add(buildJsonArray { add("slice"); add(buildJsonArray { add("coalesce"); addGet("ref"); add(" ") }); add(0); add(1) }); add(pattern) })
                    putJsonObject("layout") {
                        put("symbol-placement", "line"); put("symbol-spacing", 380); put("text-field", buildJsonArray { add("get"); add("ref") })
                        font("Noto Sans Bold"); put("text-size", 10.5); put("text-rotation-alignment", "viewport"); put("icon-rotation-alignment", "viewport"); put("text-pitch-alignment", "viewport"); put("icon-pitch-alignment", "viewport")
                        put("icon-image", "shield-$id"); put("icon-text-fit", "both"); putJsonArray("icon-text-fit-padding") { add(3); add(6); add(3); add(6) }
                    }
                    putJsonObject("paint") { put("text-color", when (id) { "a" -> "#9cc3ff"; "n" -> "#ff9dab"; else -> "#f2cc5b" }) }
                }
                addJsonObject {
                    put("id", "water-name"); put("type", "symbol"); put("source", "osm"); put("source-layer", "water_name")
                    putJsonObject("layout") { put("text-field", name()); font("Noto Sans Italic"); put("text-size", 12) }
                    textPaint(c.waterText, c.halo)
                }
                addJsonObject {
                    put("id", "housenumber"); put("type", "symbol"); put("source", "osm"); put("source-layer", "housenumber"); put("minzoom", 17)
                    putJsonObject("layout") { put("text-field", buildJsonArray { add("get"); add("housenumber") }); font("Noto Sans Regular"); put("text-size", 10) }
                    textPaint(c.muted, c.halo)
                }
                place("suburb", c.muted, c.halo, isIn("class", "suburb", "quarter", "neighbourhood", "hamlet"), zoom(11 to 11.0, 16 to 15.0), 12.0, "Noto Sans Regular")
                place("village", c.text, c.halo, isIn("class", "village"), zoom(10 to 11.0, 16 to 18.0), 10.0, "Noto Sans Regular")
                place("town", c.text, c.halo, isIn("class", "town"), zoom(7 to 11.0, 14 to 20.0), 7.0, "Noto Sans Bold")
                place("city", c.text, c.halo, isIn("class", "city"), zoom(4 to 11.0, 12 to 24.0), 4.0, "Noto Sans Bold")
                place("country", c.muted, c.halo, isIn("class", "country"), zoom(2 to 11.0, 6 to 18.0), 1.0, "Noto Sans Bold", 7.0)
            }
        }.toString()
    }

    private fun name() = buildJsonArray { add("coalesce"); addGet("name:fr"); addGet("name") }
    private fun JsonArrayBuilder.addGet(k: String) = add(buildJsonArray { add("get"); add(k) })
    private fun isIn(key: String, vararg values: String): JsonElement = buildJsonArray {
        add("in"); addGet(key); add(buildJsonArray { add("literal"); add(buildJsonArray { values.forEach { add(it) } }) })
    }
    private fun zoom(vararg stops: Pair<Int, Double>): JsonElement = buildJsonArray {
        add("interpolate"); add(buildJsonArray { add("exponential"); add(1.5) }); add(buildJsonArray { add("zoom") })
        stops.forEach { add(it.first); add(it.second) }
    }
    private fun JsonObjectBuilder.font(f: String) = putJsonArray("text-font") { add(f) }
    private fun JsonObjectBuilder.textPaint(color: String, halo: String) = putJsonObject("paint") {
        put("text-color", color); put("text-halo-color", halo); put("text-halo-width", 1.4)
    }
    private fun JsonArrayBuilder.fill(id: String, layer: String, color: String, filter: JsonElement?, min: Double? = null) = addJsonObject {
        put("id", id); put("type", "fill"); put("source", "osm"); put("source-layer", layer)
        if (min != null) put("minzoom", min)
        if (filter != null) put("filter", filter)
        putJsonObject("paint") { put("fill-color", color) }
    }
    private fun JsonArrayBuilder.line(id: String, layer: String, color: String, filter: JsonElement?, width: JsonElement, min: Double? = null, dash: Boolean = false, gap: JsonElement? = null, opacity: Double? = null) = addJsonObject {
        put("id", id); put("type", "line"); put("source", "osm"); put("source-layer", layer)
        if (min != null) put("minzoom", min)
        if (filter != null) put("filter", filter)
        putJsonObject("layout") { put("line-join", "round"); if (!dash) put("line-cap", "round") }
        putJsonObject("paint") {
            put("line-color", color); put("line-width", width)
            if (opacity != null) put("line-opacity", opacity)
            if (gap != null) put("line-gap-width", gap)
            if (dash) putJsonArray("line-dasharray") { add(3); add(2) }
        }
    }
    private fun JsonArrayBuilder.road(id: String, casing: String, color: String, classes: List<String>, width: JsonElement, min: Double) {
        val f = isIn("class", *classes.toTypedArray())
        line("$id-casing", "transportation", casing, f, zoom(10 to 0.4, 14 to 1.0, 18 to 2.0), maxOf(min, 10.0), gap = width)
        line(id, "transportation", color, f, width, min)
    }
    private fun JsonArrayBuilder.place(id: String, color: String, halo: String, filter: JsonElement, size: JsonElement, min: Double, font: String, max: Double? = null) = addJsonObject {
        put("id", "place-$id"); put("type", "symbol"); put("source", "osm"); put("source-layer", "place"); put("minzoom", min)
        if (max != null) put("maxzoom", max)
        put("filter", filter)
        putJsonObject("layout") { put("text-field", name()); font(font); put("text-size", size); put("text-max-width", 8) }
        textPaint(color, halo)
    }
}
