package fr.ynosnava.nova.core

import kotlinx.serialization.json.JsonElement
import java.net.URLEncoder
import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

val PARIS: ZoneId = ZoneId.of("Europe/Paris")

enum class LegKind(val label: String, val street: Boolean = false) {
    WALK("À pied", true), BIKE("Vélo", true), CAR("Voiture", true),
    METRO("Métro"), RER("RER / Transilien"), TRAIN("Train"), TRAM("Tram"), BUS("Bus"), COACH("Car"), FERRY("Bateau"), OTHER("Transport"),
}

enum class Severity { INFO, WARNING, BLOCKING }

data class Alert(val title: String, val text: String, val severity: Severity)

data class StopCall(
    val name: String, val at: LatLon?, val time: Instant?, val scheduled: Instant? = time,
    val track: String? = null, val cancelled: Boolean = false, val stopId: String? = null,
)

data class Leg(
    val kind: LegKind,
    val from: StopCall,
    val to: StopCall,
    val start: Instant,
    val end: Instant,
    val line: String = "",
    val color: String? = null,
    val textColor: String? = null,
    val headsign: String = "",
    val agency: String = "",
    val stops: List<StopCall> = emptyList(),
    val shape: List<LatLon> = emptyList(),
    val distance: Double = 0.0,
    val alerts: List<Alert> = emptyList(),
    val cancelled: Boolean = false,
    val realTime: Boolean = false,
) {
    val duration: Duration get() = Duration.between(start, end)
    val delayMinutes: Long get() = from.scheduled?.let { s -> from.time?.let { Duration.between(s, it).toMinutes() } } ?: 0
}

/** [before] : le trajet d'origine, quand les réglages en ont remplacé des étapes. */
data class Journey(val legs: List<Leg>, val source: String, val before: Journey? = null) {
    val start: Instant get() = legs.first().start
    val end: Instant get() = legs.last().end
    val duration: Duration get() = Duration.between(start, end)
    val transfers: Int get() = maxOf(0, legs.count { !it.kind.street } - 1)
    val alerts: List<Alert> get() = legs.flatMap { it.alerts }.distinct().sortedByDescending { it.severity }
    val blocked: Boolean get() = legs.any { it.cancelled || it.alerts.any { a -> a.severity == Severity.BLOCKING } }
}

data class StopPlace(val id: String, val name: String, val at: LatLon, val kinds: Set<LegKind>)

data class Departure(
    val line: String, val kind: LegKind, val color: String?, val textColor: String?, val headsign: String,
    val time: Instant, val scheduled: Instant, val realTime: Boolean, val cancelled: Boolean, val track: String?,
    val tripId: String, val alerts: List<Alert>,
)

data class LineReport(val line: String, val kind: LegKind, val network: String, val color: String?, val textColor: String?, val alerts: List<Alert>)

private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")
private fun coord(p: LatLon) = String.format(Locale.US, "%.6f,%.6f", p.lat, p.lon)

private fun hex(c: String?): String? = c?.removePrefix("#")?.takeIf { it.matches(Regex("[0-9a-fA-F]{6}")) }?.let { "#$it" }

private val TAGS = Regex("<[^>]+>")
internal fun plain(html: String): String = html
    .replace(Regex("(?i)<br ?/?>|</p>|</li>"), "\n").replace(TAGS, "")
    .replace("&nbsp;", " ").replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">").replace("&#39;", "'").replace("&quot;", "\"")
    .replace("&eacute;", "é").replace("&egrave;", "è").replace("&agrave;", "à").replace("&ecirc;", "ê").replace("&rsquo;", "’")
    .lines().joinToString("\n") { it.trim() }.replace(Regex("\n{2,}"), "\n").trim()

/** Transitous : horaires ouverts de la SNCF, de la RATP et des réseaux locaux. Aucune clé. */
object Transitous {
    const val SOURCE = "Transitous"
    private const val URL = "https://api.transitous.org/api"

    fun planUrl(from: LatLon, to: LatLon, time: Instant, arriveBy: Boolean = false, bike: Boolean = false, busOnly: Boolean = false, pace: Pace = Pace()): String {
        // Pas de fraction de seconde : le serveur les lit de travers et décale le départ.
        val at = time.truncatedTo(ChronoUnit.SECONDS)
        val access = if (bike) "WALK,BIKE" else "WALK"
        return "$URL/v6/plan?fromPlace=${enc(coord(from))}&toPlace=${enc(coord(to))}&time=${enc(at.toString())}" +
            "&arriveBy=$arriveBy&numItineraries=5&detailedLegs=true&useRoutedTransfers=true&directModes=" +
            "&preTransitModes=${enc(access)}&postTransitModes=${enc(access)}" +
            (if (bike) "&maxPreTransitTime=1800&maxPostTransitTime=1800" else "&maxPreTransitTime=1500&maxPostTransitTime=1500") +
            String.format(Locale.US, "&pedestrianSpeed=%.2f&cyclingSpeed=%.2f", pace.walk / 3.6, pace.bike / 3.6) +
            (if (busOnly) "&transitModes=BUS" else "")
    }

    fun stopsUrl(around: LatLon, radius: Double = 700.0): String {
        val min = offset(offset(around, radius, 180.0), radius, 270.0)
        val max = offset(offset(around, radius, 0.0), radius, 90.0)
        return "$URL/v6/map/stops?min=${enc(coord(min))}&max=${enc(coord(max))}&grouped=true"
    }

    fun stopSearchUrl(text: String, near: LatLon?) = "$URL/v1/geocode?text=${enc(text)}&type=STOP&language=fr" + (near?.let { "&place=${enc(coord(it))}" } ?: "")
    fun departuresUrl(stopId: String, n: Int = 40) = "$URL/v6/stoptimes?stopId=${enc(stopId)}&n=$n&radius=150"
    fun tripUrl(tripId: String) = "$URL/v6/trip?tripId=${enc(tripId)}"

    fun parsePlan(body: String): List<Journey> = parse(body).arr("itineraries").mapNotNull(::journey)
    fun parseTrip(body: String): Journey? = journey(json.parseToJsonElement(body))

    private fun journey(e: JsonElement): Journey? {
        val legs = e.arr("legs").mapNotNull(::leg)
            // Un quai qu'on quitte et retrouve aussitôt : des correspondances de zéro mètre.
            .filterNot { it.kind == LegKind.WALK && it.distance < 1 && it.duration.isZero }
        return if (legs.isEmpty()) null else Journey(legs, SOURCE)
    }

    private fun instant(s: String?): Instant? = s?.let { runCatching { Instant.parse(it) }.getOrNull() ?: runCatching { java.time.OffsetDateTime.parse(it).toInstant() }.getOrNull() }

    private fun kind(mode: String?, line: String? = null): LegKind = when (mode) {
        "WALK" -> LegKind.WALK
        "BIKE", "RENTAL" -> LegKind.BIKE
        "CAR", "CAR_PARKING", "CAR_DROPOFF", "ODM", "RIDE_SHARING" -> LegKind.CAR
        "SUBWAY", "METRO" -> LegKind.METRO
        "SUBURBAN" -> LegKind.RER
        "REGIONAL_RAIL" -> if (line != null && line.length == 1 && line[0] in 'A'..'V') LegKind.RER else LegKind.TRAIN
        "RAIL", "HIGHSPEED_RAIL", "LONG_DISTANCE", "NIGHT_RAIL", "REGIONAL_FAST_RAIL" -> LegKind.TRAIN
        "TRAM" -> LegKind.TRAM
        "BUS" -> LegKind.BUS
        "COACH" -> LegKind.COACH
        "FERRY" -> LegKind.FERRY
        else -> LegKind.OTHER
    }

    /** Les RER affichent un code de mission (« IVIS ») : on préfère le nom du terminus. */
    private fun direction(e: JsonElement): String {
        val h = e.str("headsign") ?: ""
        val end = e.obj("tripTo").str("name")
        return if (end != null && (h.isBlank() || h.matches(Regex("[A-Z]{4}\\d*")))) (if (h.isBlank()) end else "$end ($h)") else h
    }

    private fun call(e: JsonElement?, departure: Boolean): StopCall {
        val t = instant(e.str(if (departure) "departure" else "arrival") ?: e.str(if (departure) "arrival" else "departure"))
        val s = instant(e.str(if (departure) "scheduledDeparture" else "scheduledArrival") ?: e.str(if (departure) "scheduledArrival" else "scheduledDeparture"))
        val lat = e.num("lat")
        val lon = e.num("lon")
        val name = when (val n = e.str("name") ?: "") { "START" -> "Départ"; "END" -> "Arrivée"; else -> n }
        return StopCall(name, if (lat != null && lon != null) LatLon(lat, lon) else null, t, s ?: t, e.str("track"), e.bool("cancelled"), e.str("stopId"))
    }

    private fun leg(e: JsonElement): Leg? {
        val start = instant(e.str("startTime")) ?: return null
        val end = instant(e.str("endTime")) ?: return null
        val line = e.str("displayName") ?: e.str("routeShortName") ?: ""
        val g = e.obj("legGeometry")
        val from = call(e.obj("from"), true)
        val to = call(e.obj("to"), false)
        val shape = g.str("points")?.takeIf { it.isNotEmpty() }?.let { runCatching { decodePolyline(it, g.num("precision")?.toInt() ?: 6) }.getOrNull() }.orEmpty()
        val k = kind(e.str("mode"), line)
        return Leg(
            kind = k, from = from, to = to, start = start, end = end,
            line = if (k.street) "" else line,
            color = hex(e.str("routeColor")), textColor = hex(e.str("routeTextColor")),
            headsign = direction(e), agency = e.str("agencyName") ?: "",
            stops = e.arr("intermediateStops").map { call(it, true) },
            shape = shape.ifEmpty { listOfNotNull(from.at, to.at) },
            distance = e.num("distance") ?: 0.0,
            alerts = (e.arr("alerts") + (if (k.street) emptyList() else e.obj("from").arr("alerts") + e.obj("to").arr("alerts")))
                .mapNotNull { alert(it, start, end) }.distinct(),
            cancelled = e.bool("cancelled"),
            realTime = e.bool("realTime"),
        )
    }

    /** Ne garde que ce qui touche la période du trajet : un chantier de nuit ne gêne pas le matin. */
    internal fun alert(e: JsonElement, from: Instant, to: Instant): Alert? {
        val periods = e.arr("impactPeriod")
        val active = periods.isEmpty() || periods.any { p ->
            val a = instant(p.str("start"))
            // Une fin à l'époque Unix (1970) signifie « jusqu'à nouvel ordre ».
            val b = instant(p.str("end"))?.takeIf { it.epochSecond > 0 }
            (a == null || a <= to) && (b == null || b >= from)
        }
        if (!active) return null
        val severity = when (e.str("effect")) {
            "NO_SERVICE" -> Severity.BLOCKING
            "REDUCED_SERVICE", "SIGNIFICANT_DELAYS", "DETOUR", "MODIFIED_SERVICE", "STOP_MOVED" -> Severity.WARNING
            else -> Severity.INFO
        }
        val title = plain(e.str("headerText") ?: "")
        val text = plain(e.str("descriptionText") ?: "")
        if (title.isBlank() && text.isBlank()) return null
        return Alert(title.ifBlank { text.lineSequence().first() }, text, severity)
    }

    fun parseStops(body: String): List<StopPlace> = (json.parseToJsonElement(body) as? kotlinx.serialization.json.JsonArray).orEmpty().mapNotNull { e ->
        StopPlace(
            e.str("stopId") ?: e.str("id") ?: return@mapNotNull null, e.str("name") ?: return@mapNotNull null,
            LatLon(e.num("lat") ?: return@mapNotNull null, e.num("lon") ?: return@mapNotNull null),
            e.arr("modes").mapNotNull { it.text }.map { kind(it) }.toSet(),
        )
    }

    fun parseDepartures(body: String): List<Departure> = parse(body).arr("stopTimes").mapNotNull { e ->
        val c = call(e.obj("place"), true)
        val time = c.time ?: return@mapNotNull null
        val line = e.str("displayName") ?: e.str("routeShortName") ?: ""
        Departure(
            line, kind(e.str("mode"), line), hex(e.str("routeColor")), hex(e.str("routeTextColor")), direction(e),
            time, c.scheduled ?: time, e.bool("realTime"), e.bool("cancelled") || e.bool("tripCancelled"), c.track, e.str("tripId") ?: "",
            (e.arr("alerts") + e.obj("place").arr("alerts")).mapNotNull { alert(it, time, time) }.distinct(),
        )
    }
}

/** Navitia : le moteur commun aux API officielles d'Île-de-France Mobilités (RATP) et de la SNCF. */
class Navitia(val source: String, private val root: String, private val reports: String, val header: String) {
    companion object {
        /** RATP, RER, Transilien, bus franciliens. Clé gratuite sur prim.iledefrance-mobilites.fr. */
        val PRIM = Navitia("Île-de-France Mobilités", "https://prim.iledefrance-mobilites.fr/marketplace/v2/navitia", "https://prim.iledefrance-mobilites.fr/marketplace/v2/navitia/line_reports", "apikey")
        /** TGV, Intercités, TER. Clé gratuite sur numerique.sncf.com. */
        val SNCF = Navitia("SNCF", "https://api.sncf.com/v1/coverage/sncf", "https://api.sncf.com/v1/coverage/sncf", "Authorization")
        private val COMPACT = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss")
        fun inIleDeFrance(p: LatLon) = p.lat in 48.12..49.24 && p.lon in 1.44..3.56
    }

    /** La même demande, adressée au relais personnel qui garde les clés. Voir relais/transports.php. */
    fun viaRelay(relay: String, url: String): String =
        relay.trim() + "?r=" + (if (this === PRIM) "prim/" else "sncf/") + url.removePrefix("$root/").replaceFirst('?', '&')

    private fun lonlat(p: LatLon) = String.format(Locale.US, "%.6f;%.6f", p.lon, p.lat)

    fun planUrl(from: LatLon, to: LatLon, time: Instant, arriveBy: Boolean = false, bike: Boolean = false, pace: Pace = Pace()): String {
        val access = if (bike) listOf("walking", "bike") else listOf("walking")
        return "$root/journeys?from=${enc(lonlat(from))}&to=${enc(lonlat(to))}&datetime=${COMPACT.format(time.atZone(PARIS))}" +
            "&datetime_represents=${if (arriveBy) "arrival" else "departure"}&data_freshness=realtime&min_nb_journeys=4&max_duration_to_pt=1800" +
            String.format(Locale.US, "&walking_speed=%.2f&bike_speed=%.2f", pace.walk / 3.6, pace.bike / 3.6) +
            access.joinToString("") { "&first_section_mode%5B%5D=$it&last_section_mode%5B%5D=$it" }
    }

    fun reportsUrl(): String = if (this === PRIM) "$reports/line_reports?count=200&forbidden_uris%5B%5D=physical_mode%3ABus"
        else "$reports/disruptions?count=60&since=${COMPACT.format(LocalDateTime.now(PARIS).minusHours(12).truncatedTo(ChronoUnit.HOURS))}"

    private fun instant(s: String?): Instant? = s?.let { runCatching { LocalDateTime.parse(it, COMPACT).atZone(PARIS).toInstant() }.getOrNull() }

    private fun point(e: JsonElement?): LatLon? {
        val c = e.obj("stop_point").obj("coord") ?: e.obj("stop_area").obj("coord") ?: e.obj("address").obj("coord") ?: e.obj("poi").obj("coord") ?: e.obj("coord")
        return LatLon(c.num("lat") ?: return null, c.num("lon") ?: return null)
    }

    private fun kind(physical: String?): LegKind {
        val m = physical?.lowercase() ?: return LegKind.OTHER
        return when {
            "metro" in m || "métro" in m -> LegKind.METRO
            "rer" in m || "rapidtransit" in m || "transilien" in m || "localtrain" in m -> LegKind.RER
            "tram" in m -> LegKind.TRAM
            "coach" in m || "autocar" in m -> LegKind.COACH
            "bus" in m -> LegKind.BUS
            "train" in m || "tgv" in m || "ter" in m || "intercit" in m -> LegKind.TRAIN
            "ferry" in m || "boat" in m -> LegKind.FERRY
            else -> LegKind.OTHER
        }
    }

    private fun name(e: JsonElement?): String =
        (e.obj("stop_point").str("name") ?: e.obj("stop_area").str("name") ?: e.obj("address").str("name") ?: e.str("name") ?: "").substringBefore(" (")

    fun parsePlan(body: String): List<Journey> {
        val root = parse(body)
        val disruptions = disruptions(root)
        return root.arr("journeys").mapNotNull { j ->
            val legs = j.arr("sections").mapNotNull { leg(it, disruptions) }
            // Un trajet sans aucun transport n'a rien à faire dans cette liste.
            if (legs.none { !it.kind.street }) null else Journey(legs, source)
        }
    }

    private fun disruptions(root: JsonElement): Map<String, Alert> = root.arr("disruptions").mapNotNull { d ->
        if (d.str("status") == "past") return@mapNotNull null
        val id = d.str("id") ?: return@mapNotNull null
        val messages = d.arr("messages").mapNotNull { m -> m.str("text")?.let { (m.obj("channel").arr("types").mapNotNull { t -> t.text }) to plain(it) } }
        val severity = d.obj("severity")
        val title = messages.firstOrNull { "title" in it.first }?.second ?: messages.minByOrNull { it.second.length }?.second ?: d.str("cause") ?: return@mapNotNull null
        val text = messages.filter { it.second != title }.maxByOrNull { it.second.length }?.second ?: ""
        val level = when (severity.str("effect")) {
            "NO_SERVICE" -> Severity.BLOCKING
            "SIGNIFICANT_DELAYS", "REDUCED_SERVICE", "DETOUR", "MODIFIED_SERVICE", "STOP_MOVED" -> Severity.WARNING
            else -> if (severity.str("name")?.contains("bloqu", true) == true) Severity.BLOCKING else Severity.INFO
        }
        id to Alert(title, text, level)
    }.toMap()

    private fun links(e: JsonElement?, d: Map<String, Alert>) = e.arr("links").filter { it.str("type") == "disruption" }.mapNotNull { d[it.str("id")] }

    private fun leg(s: JsonElement, disruptions: Map<String, Alert>): Leg? {
        val start = instant(s.str("departure_date_time")) ?: return null
        val end = instant(s.str("arrival_date_time")) ?: return null
        val info = s.obj("display_informations")
        val k = when (s.str("type")) {
            "public_transport", "on_demand_transport" -> kind(info.str("physical_mode")).let { if (it == LegKind.OTHER) kind(info.str("commercial_mode")) else it }
            "street_network", "transfer", "crow_fly" -> when (s.str("mode") ?: s.str("transfer_type")) {
                "bike", "bss" -> LegKind.BIKE
                "car", "ridesharing", "taxi", "carnopark" -> LegKind.CAR
                else -> LegKind.WALK
            }
            else -> return null
        }
        if (k.street && Duration.between(start, end).isZero) return null
        val calls = s.arr("stop_date_times").map { c ->
            StopCall(name(c).ifBlank { c.obj("stop_point").str("name") ?: "" }, point(c), instant(c.str("departure_date_time")), instant(c.str("base_departure_date_time") ?: c.str("departure_date_time")))
        }
        val shape = s.obj("geojson").arr("coordinates").mapNotNull { c ->
            val a = c as? kotlinx.serialization.json.JsonArray ?: return@mapNotNull null
            LatLon(a.getOrNull(1)?.text?.toDoubleOrNull() ?: return@mapNotNull null, a.getOrNull(0)?.text?.toDoubleOrNull() ?: return@mapNotNull null)
        }
        val from = StopCall(name(s.obj("from")), point(s.obj("from")), start, instant(s.str("base_departure_date_time")) ?: start)
        val to = StopCall(name(s.obj("to")), point(s.obj("to")), end, instant(s.str("base_arrival_date_time")) ?: end)
        return Leg(
            k, from, to, start, end,
            line = if (k.street) "" else info.str("code")?.ifBlank { null } ?: info.str("label") ?: info.str("name") ?: "",
            color = hex(info.str("color")), textColor = hex(info.str("text_color")),
            headsign = (info.str("direction") ?: info.str("headsign") ?: "").substringBefore(" ("), agency = info.str("network") ?: "",
            stops = calls.drop(1).dropLast(1), shape = shape.ifEmpty { listOfNotNull(from.at, to.at) },
            distance = s.obj("geojson").arr("properties").firstOrNull().num("length") ?: 0.0,
            alerts = links(info, disruptions).distinct(), realTime = s.str("data_freshness") == "realtime",
        )
    }

    /** L'info trafic : une entrée par ligne perturbée, la plus grave d'abord. */
    fun parseReports(body: String): List<LineReport> {
        val root = parse(body)
        val disruptions = disruptions(root)
        val byLine = HashMap<String, MutableSet<Alert>>()
        for (d in root.arr("disruptions")) {
            val a = disruptions[d.str("id")] ?: continue
            for (o in d.arr("impacted_objects")) {
                val p = o.obj("pt_object")
                if (p.str("embedded_type") == "line") byLine.getOrPut(p.str("id") ?: continue) { LinkedHashSet() } += a
            }
        }
        val lines = root.arr("line_reports").mapNotNull { r ->
            val l = r.obj("line") ?: return@mapNotNull null
            val alerts = LinkedHashSet<Alert>(links(l, disruptions))
            byLine[l.str("id")]?.let(alerts::addAll)
            r.arr("pt_objects").forEach { o -> alerts += links(o, disruptions) + links(o.obj(o.str("embedded_type") ?: ""), disruptions) }
            if (alerts.isEmpty()) return@mapNotNull null
            LineReport(
                l.str("code") ?: l.str("name") ?: "", kind(l.arr("physical_modes").firstOrNull().str("id") ?: l.obj("commercial_mode").str("name")),
                l.obj("network").str("name") ?: "", hex(l.str("color")), hex(l.str("text_color")), alerts.sortedByDescending { it.severity },
            )
        }
        if (lines.isNotEmpty() || root.arr("line_reports").isNotEmpty()) {
            return lines.sortedWith(compareByDescending<LineReport> { it.alerts.first().severity }.thenBy { it.kind }.thenBy { it.line })
        }
        // La SNCF ne range pas ses perturbations par ligne : on montre le train touché.
        return root.arr("disruptions").mapNotNull { d ->
            val a = disruptions[d.str("id")] ?: return@mapNotNull null
            val trip = d.arr("impacted_objects").firstOrNull().obj("pt_object")
            LineReport(trip.obj("trip").str("name") ?: trip.str("name") ?: "Train", LegKind.TRAIN, "SNCF", null, null, listOf(a))
        }.sortedByDescending { it.alerts.first().severity }
    }
}
