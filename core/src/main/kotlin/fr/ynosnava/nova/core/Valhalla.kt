package fr.ynosnava.nova.core

import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import kotlin.math.roundToInt

/** Calcul d'itinéraire par Valhalla (serveur public FOSSGIS, données OpenStreetMap). */
object Valhalla {
    const val URL = "https://valhalla1.openstreetmap.de"

    fun routeBody(from: LatLon, to: LatLon, mode: TravelMode, options: RouteOptions, heading: Double? = null, alternates: Int = 0, via: List<LatLon> = emptyList()): String =
        buildJsonObject {
            putJsonArray("locations") {
                addJsonObject {
                    put("lat", from.lat); put("lon", from.lon)
                    if (heading != null && mode == TravelMode.CAR) {
                        put("heading", heading.roundToInt() % 360); put("heading_tolerance", 60)
                    }
                }
                for (p in via) addJsonObject { put("lat", p.lat); put("lon", p.lon) }
                addJsonObject { put("lat", to.lat); put("lon", to.lon) }
            }
            put("costing", mode.costing)
            put("format", "osrm")
            put("language", "fr-FR")
            put("units", "kilometers")
            // Avec des étapes, le serveur ne propose jamais qu'un seul itinéraire.
            if (alternates > 0 && via.isEmpty()) put("alternates", alternates)
            putJsonObject("filters") {
                putJsonArray("attributes") { add("shape_attributes.speed_limit") }
                put("action", "include")
            }
            putJsonObject("costing_options") {
                putJsonObject(mode.costing) {
                    if (mode == TravelMode.CAR) {
                        if (options.avoidTolls) { put("use_tolls", 0); put("toll_booth_penalty", 1800) }
                        if (options.avoidHighways) put("use_highways", 0)
                    }
                    if (mode == TravelMode.BIKE) { put("bicycle_type", "Hybrid"); put("use_roads", 0.25); put("cycling_speed", options.pace.bike) }
                    if (mode == TravelMode.WALK) put("walking_speed", options.pace.walk)
                    if (options.avoidFerries) put("use_ferry", 0)
                }
            }
        }.toString()

    fun locateBody(at: LatLon, heading: Double): String = buildJsonObject {
        putJsonArray("locations") {
            addJsonObject {
                put("lat", at.lat); put("lon", at.lon)
                put("heading", heading.roundToInt() % 360); put("heading_tolerance", 45)
            }
        }
        put("costing", "auto")
        put("verbose", true)
    }.toString()

    /** La route sous les roues : sa limitation, 0 si inconnue, et ses noms. */
    data class Here(val limit: Int, val roads: List<String>)

    fun parseHere(body: String): Here {
        val first = (json.parseToJsonElement(body) as? kotlinx.serialization.json.JsonArray)?.firstOrNull()
        val edge = first.arr("edges").minByOrNull { it.num("distance") ?: 1e9 }?.takeIf { (it.num("distance") ?: 1e9) <= 30 } ?: return Here(0, emptyList())
        val info = edge.obj("edge_info")
        return Here(info.num("speed_limit")?.toInt()?.takeIf { it in 5..130 } ?: 0, info.arr("names").mapNotNull { (it as? kotlinx.serialization.json.JsonPrimitive)?.content })
    }

    fun parseRoutes(body: String, mode: TravelMode): List<Route> = parse(body).arr("routes").mapNotNull { parseRoute(it, mode) }

    private fun parseRoute(route: kotlinx.serialization.json.JsonElement, mode: TravelMode): Route? {
        val path = Path(decodePolyline(route.str("geometry") ?: return null))
        if (path.points.size < 2) return null
        val legs = route.arr("legs").ifEmpty { return null }
        val limits = IntArray(path.points.size - 1)
        val steps = ArrayList<Step>()
        val lanes = ArrayList<LaneGroup>()
        val tolls = ArrayList<Double>()
        var toll = false
        var motorway = false
        var ferry = false
        val stops = ArrayList<Double>()
        // Une étape coupe le trajet en deux ; les numéros de points repartent alors de zéro.
        var base = 0
        var entered: kotlinx.serialization.json.JsonElement? = null
        for ((n, leg) in legs.withIndex()) {
            val speeds = leg.obj("annotation").arr("maxspeed")
            speeds.forEachIndexed { i, s -> if (base + i < limits.size) limits[base + i] = s.num("speed")?.toInt()?.takeIf { it in 5..130 } ?: 0 }
            for (s in leg.arr("steps")) {
                val intersections = s.arr("intersections")
                val along = intersections.firstOrNull().num("geometry_index")?.let { path.cumulative.getOrNull(base + it.toInt()) }
                    ?: steps.lastOrNull()?.let { it.along + it.length } ?: 0.0
                for (x in intersections) {
                    val at = x.num("geometry_index")?.let { path.cumulative.getOrNull(base + it.toInt()) } ?: continue
                    val classes = x.arr("classes").mapNotNull { it.text }
                    if ("toll" in classes) toll = true
                    if ("motorway" in classes) motorway = true
                    if ("ferry" in classes) ferry = true
                    if (x.obj("toll_collection") != null) tolls += at
                    val group = x.arr("lanes").map(::lane)
                    if (group.size > 1 && group.any { it.good } && group.any { it.arrows.isNotEmpty() }) lanes += LaneGroup(at, group)
                }
                if (s.str("mode") == "ferry") ferry = true
                val m = s.obj("maneuver") ?: continue
                val type = m.str("type") ?: ""
                val length = s.num("distance") ?: 0.0
                val duration = s.num("duration") ?: 0.0
                // « Quittez le rond-point » n'apprend rien : la consigne d'entrée donne déjà la sortie.
                val previous = steps.lastOrNull()
                if (type.startsWith("exit ") && previous?.turn == Turn.ROUNDABOUT) {
                    steps[steps.lastIndex] = previous.copy(
                        length = previous.length + length,
                        duration = previous.duration + duration,
                        road = previous.road.ifBlank { s.str("name") ?: "" },
                        ref = previous.ref.ifBlank { s.str("ref") ?: "" },
                        ring = ring(entered, m),
                    )
                    continue
                }
                entered = s
                steps += Step(
                    turn = turn(type, m.str("modifier") ?: "", s.str("mode") == "ferry"),
                    roundaboutExit = m.num("exit")?.toInt(),
                    instruction = m.str("instruction") ?: "",
                    road = s.str("name") ?: "",
                    ref = s.str("ref") ?: "",
                    sign = sign(s.str("destinations"), s.str("exits")),
                    along = along,
                    length = length,
                    duration = duration,
                )
            }
            if (n < legs.lastIndex) {
                val points = speeds.size.takeIf { it > 0 } ?: leg.arr("steps").lastOrNull().arr("intersections").lastOrNull().num("geometry_index")?.toInt() ?: return null
                base += points
                val at = path.cumulative.getOrNull(base) ?: return null
                stops += at
                steps.lastOrNull()?.takeIf { it.turn == Turn.ARRIVE }?.let { steps[steps.lastIndex] = it.copy(instruction = "Vous arrivez à votre étape.", along = at) }
            }
        }
        if (steps.isEmpty()) return null
        return Route(mode, path, steps, route.num("duration") ?: 0.0, limits, lanes, tolls.sorted(), toll || tolls.isNotEmpty(), motorway, ferry, stops)
    }

    /** Les sorties croisées sur l'anneau, puis la nôtre. Rien quand on y roule à gauche. */
    private fun ring(entered: kotlinx.serialization.json.JsonElement?, exit: kotlinx.serialization.json.JsonObject): Ring? {
        if (entered.str("driving_side") == "left") return null
        val m = entered.obj("maneuver")
        val passed = entered.arr("intersections").flatMap { x ->
            val out = x.num("out")?.toInt()
            val open = x.arr("entry").map { it.text == "true" }
            x.arr("bearings").mapIndexedNotNull { i, b -> b.text?.toDoubleOrNull()?.takeIf { i != out && open.getOrNull(i) == true } }
        }
        return Ring.of(m.num("bearing_before") ?: return null, passed, exit.num("bearing_after") ?: return null, m.num("exit")?.toInt())
    }

    private fun arrow(s: String?): LaneArrow? = when (s) {
        "left" -> LaneArrow.LEFT
        "slight left" -> LaneArrow.SLIGHT_LEFT
        "sharp left" -> LaneArrow.SHARP_LEFT
        "straight" -> LaneArrow.STRAIGHT
        "slight right" -> LaneArrow.SLIGHT_RIGHT
        "right" -> LaneArrow.RIGHT
        "sharp right" -> LaneArrow.SHARP_RIGHT
        "uturn" -> LaneArrow.UTURN
        else -> null
    }

    private fun lane(e: kotlinx.serialization.json.JsonElement): Lane {
        val good = e.bool("active") || e.bool("valid")
        return Lane(e.arr("indications").mapNotNull { arrow(it.text) }, good, arrow(e.str("valid_indication")).takeIf { good })
    }

    /** « A 6b: Bordeaux, Nantes, Lyon » → refs [A 6b], directions [Bordeaux, Nantes, Lyon]. */
    fun sign(destinations: String?, exits: String?): Sign? {
        if (destinations.isNullOrBlank() && exits.isNullOrBlank()) return null
        val d = destinations ?: ""
        val cut = d.indexOf(": ")
        val refs = if (cut > 0) d.substring(0, cut).split(",", ";").map { it.trim() } else emptyList()
        val towards = (if (cut > 0) d.substring(cut + 2) else d).split(",").map { it.trim() }.filter { it.isNotEmpty() && it !in refs }
        return Sign(refs.filter { it.isNotEmpty() }, towards.distinct(), exits?.takeIf { it.isNotBlank() })
    }

    private fun turn(type: String, modifier: String, ferry: Boolean): Turn {
        val left = "left" in modifier
        return when {
            ferry -> Turn.FERRY
            type == "depart" -> Turn.DEPART
            type == "arrive" -> Turn.ARRIVE
            type == "roundabout" || type == "rotary" -> Turn.ROUNDABOUT
            type == "merge" -> Turn.MERGE
            type == "off ramp" -> if (left) Turn.EXIT_LEFT else Turn.EXIT_RIGHT
            type == "fork" -> if (left) Turn.FORK_LEFT else Turn.FORK_RIGHT
            modifier == "uturn" -> Turn.UTURN
            modifier == "sharp left" -> Turn.SHARP_LEFT
            modifier == "left" -> Turn.LEFT
            modifier == "slight left" -> Turn.SLIGHT_LEFT
            modifier == "sharp right" -> Turn.SHARP_RIGHT
            modifier == "right" -> Turn.RIGHT
            modifier == "slight right" -> Turn.SLIGHT_RIGHT
            else -> Turn.STRAIGHT
        }
    }
}
