package fr.ynosnava.nova.data

import android.content.Context
import android.util.Log
import fr.ynosnava.nova.BuildConfig
import fr.ynosnava.nova.core.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.io.IOException
import java.time.Duration
import java.time.Instant
import java.util.concurrent.TimeUnit

class ApiException(val code: Int, message: String) : IOException(message)

/** Le relais personnel explique lui-même ce qui cloche. */
class RelayException(message: String) : IOException(message)

/** Tous les échanges avec l'extérieur passent ici. */
object Repository {
    private const val TAG = "Nova"
    private lateinit var files: File
    private val JSON = "application/json".toMediaType()
    private val http = OkHttpClient.Builder()
        .callTimeout(40, TimeUnit.SECONDS).connectTimeout(12, TimeUnit.SECONDS).readTimeout(35, TimeUnit.SECONDS)
        // Transitous et OpenStreetMap demandent qu'une appli dise qui elle est.
        .addInterceptor { it.proceed(it.request().newBuilder().header("User-Agent", "Nova-Maps/${BuildConfig.VERSION_NAME} (+https://github.com/YnosNava/Nova-Maps)").build()) }
        .build()

    fun init(context: Context) { files = context.filesDir }

    private suspend fun call(url: String, body: String? = null, header: Pair<String, String>? = null, charset: java.nio.charset.Charset? = null, relay: Boolean = false): String = withContext(Dispatchers.IO) {
        val r = Request.Builder().url(url).apply {
            if (body != null) post(body.toRequestBody(JSON))
            if (header != null) header(header.first, header.second)
        }.build()
        http.newCall(r).execute().use { res ->
            val text = if (charset != null) String(res.body.bytes(), charset) else res.body.string()
            if (!res.isSuccessful) {
                Log.w(TAG, "${r.url.host} a répondu ${res.code}")
                if (relay) Regex("\"erreur\":\"([^\"]+)\"").find(text)?.let { throw RelayException(it.groupValues[1]) }
                throw ApiException(res.code, "${r.url.host} : erreur ${res.code}")
            }
            text
        }
    }

    // --- Recherche ---

    suspend fun search(text: String, near: LatLon?): List<Place> = coroutineScope {
        val photon = async { attempt { Geocoder.parsePhoton(call(Geocoder.photonUrl(text, near))) } }
        val ban = async { if (text.length < 3) Result.success(emptyList()) else attempt { Geocoder.parseBan(call(Geocoder.banUrl(text, near))) } }
        val a = photon.await(); val b = ban.await()
        if (a.isFailure && b.isFailure) throw a.exceptionOrNull()!!
        Geocoder.merge(text, a.getOrDefault(emptyList()), b.getOrDefault(emptyList()))
    }

    /** Tous les résultats d'un cadre de carte. */
    suspend fun searchArea(text: String, south: LatLon, north: LatLon): List<Place> = Geocoder.distinct(Geocoder.parsePhoton(call(Geocoder.areaUrl(text, south, north))))

    suspend fun reverse(at: LatLon): Place {
        val p = attempt { Geocoder.parsePhoton(call(Geocoder.reverseUrl(at))).firstOrNull() }.getOrNull()
        return p?.copy(at = at) ?: Place("Point sur la carte", "%.5f, %.5f".format(java.util.Locale.US, at.lat, at.lon), at)
    }

    // --- Itinéraires ---

    private val valhalla = Mutex()
    private var lastValhalla = 0L

    /** Le serveur public accepte une requête par seconde : on fait la queue. */
    private suspend fun askValhalla(path: String, body: String): String = valhalla.withLock {
        val wait = lastValhalla + 1050 - System.currentTimeMillis()
        if (wait > 0) delay(wait)
        try { call("${Valhalla.URL}/$path", body) } finally { lastValhalla = System.currentTimeMillis() }
    }

    suspend fun routes(from: LatLon, to: LatLon, mode: TravelMode, options: RouteOptions, heading: Double? = null, alternates: Int = 0, via: List<Place> = emptyList()): List<Route> {
        val body = askValhalla("route", Valhalla.routeBody(from, to, mode, options, heading, alternates, via.map { it.at }))
        return withContext(Dispatchers.Default) {
            // Au départ de maintenant ; la préparation du trajet recompte si l'on part plus tard.
            val timed = Valhalla.parseRoutes(body, mode).map { Traffic.at(it.named(via.map { p -> p.name }), Instant.now()) }
            if (mode == TravelMode.CAR) timed.sortedBy { it.duration } else timed
        }.ifEmpty { throw IOException("Aucun itinéraire trouvé") }
    }

    suspend fun here(at: LatLon, heading: Double): Valhalla.Here = Valhalla.parseHere(askValhalla("locate", Valhalla.locateBody(at, heading)))

    // --- Partage de position ---

    /** L'adresse des partages. Changée seulement par les essais. */
    var site = "https://nova-maps.fr"

    /** [action] : creer, pos, fond, fin ou stop. */
    suspend fun share(action: String, body: String, id: String = "", token: String = ""): Sharing.Reply {
        val text = call("$site/partage.php?a=$action" + if (id.isEmpty()) "" else "&id=$id", body, if (token.isEmpty()) null else "X-Nova-Jeton" to token, relay = true)
        val r = runCatching { Sharing.reply(text) }.getOrNull()
        return r?.takeIf { it.ok } ?: throw IOException("Le serveur de partage n'est pas prêt.")
    }

    // --- Zones radar ---

    @Volatile private var radarCache: List<Radar>? = null
    private val radarLock = Mutex()

    suspend fun radars(): List<Radar> = radarCache ?: radarLock.withLock {
        radarCache?.let { return@withLock it }
        // L'ancienne liste ne connaissait ni le sens ni la route.
        File(files, "radars.csv").delete()
        val f = File(files, "radars.json")
        val stale = !f.exists() || System.currentTimeMillis() - f.lastModified() > TimeUnit.DAYS.toMillis(15)
        if (stale) attempt { call(Radars.URL) }.onSuccess { if (Radars.parse(it).size > 1000) f.writeText(it) }
        val list = withContext(Dispatchers.Default) { if (f.exists()) Radars.parse(f.readText()) else emptyList() }
        if (list.isNotEmpty()) radarCache = list
        list
    }

    suspend fun hazards(route: Route): List<Hazard> {
        if (route.mode != TravelMode.CAR) return emptyList()
        val list = radars()
        return withContext(Dispatchers.Default) { Radars.along(route, list) }
    }

    // --- Carburants ---

    @Volatile private var stationCache: List<Station>? = null
    private val stationLock = Mutex()

    /** Toutes les stations de France, rafraîchies toutes les trois heures. Sans réseau, les dernières connues. */
    suspend fun stations(): List<Station> = stationLock.withLock {
        val f = File(files, "stations.json")
        val stale = System.currentTimeMillis() - f.lastModified() > TimeUnit.HOURS.toMillis(3)
        stationCache?.takeIf { !stale }?.let { return@withLock it }
        if (stale) {
            val body = attempt { call(Fuels.url) }
            val fresh = body.getOrNull()?.let { withContext(Dispatchers.Default) { runCatching { Fuels.stations(it) }.getOrNull() } }
            if (fresh != null && fresh.size > 1000) {
                withContext(Dispatchers.IO) { f.writeText(body.getOrThrow()) }
                stationCache = fresh
                return@withLock fresh
            }
            body.exceptionOrNull()?.let { if (!f.exists()) throw it }
        }
        stationCache ?: withContext(Dispatchers.Default) { if (f.exists()) Fuels.stations(f.readText()) else emptyList() }.also { stationCache = it }
    }

    // --- Bornes électriques ---

    @Volatile private var chargerCache: List<Station>? = null
    private val chargerLock = Mutex()

    /** Les prix bougent : on reprend la liste une fois par jour, et elle sert hors réseau. */
    suspend fun chargers(): List<Station> = chargerLock.withLock {
        val f = File(files, "bornes.json")
        val stale = System.currentTimeMillis() - f.lastModified() > TimeUnit.DAYS.toMillis(1)
        chargerCache?.takeIf { !stale }?.let { return@withLock it }
        if (stale) {
            val r = attempt { call(Chargers.URL) }.mapCatching { body -> body to withContext(Dispatchers.Default) { Chargers.parse(body) } }
            r.getOrNull()?.let { (body, list) -> if (list.size > 10_000) { withContext(Dispatchers.IO) { f.writeText(body) }; chargerCache = list; return@withLock list } }
            if (!f.exists()) throw r.exceptionOrNull() ?: IOException("Bornes incomplètes")
        }
        chargerCache ?: withContext(Dispatchers.Default) { Chargers.parse(f.readText()) }.also { chargerCache = it }
    }

    // --- Lignes ferrées ---

    /** Le tracé des lignes bouge peu : une fois par mois suffit, puis il sert hors réseau. */
    suspend fun rails(): List<Track> {
        val f = File(files, "lignes.json")
        val stale = System.currentTimeMillis() - f.lastModified() > TimeUnit.DAYS.toMillis(30)
        if (stale) {
            val r = attempt { call(Rails.url) }.mapCatching { body -> body to withContext(Dispatchers.Default) { Rails.parse(body) } }
            r.getOrNull()?.let { (body, list) -> if (list.size > 500) { withContext(Dispatchers.IO) { f.writeText(body) }; return list } }
            if (!f.exists()) throw r.exceptionOrNull() ?: IOException("Lignes incomplètes")
        }
        return withContext(Dispatchers.Default) { Rails.parse(f.readText()) }
    }

    // --- Transports ---

    suspend fun journeys(from: LatLon, to: LatLon, time: Instant, arriveBy: Boolean, bike: Boolean): List<Journey> = coroutineScope {
        val p = Settings.now
        val idf = Navitia.inIleDeFrance(from) && Navitia.inIleDeFrance(to)
        val official = when {
            idf && p.hasPrim -> Navitia.PRIM
            !idf && p.hasSncf -> Navitia.SNCF
            else -> null
        }
        val a = official?.let { api -> async { attempt { api.parsePlan(ask(api, api.planUrl(from, to, time, arriveBy, bike, p.options.pace))) } } }
        val b = async { attempt { Transitous.parsePlan(call(Transitous.planUrl(from, to, time, arriveBy, bike, pace = p.options.pace))).filter { j -> j.legs.any { !it.kind.street } } } }
        val ra = a?.await(); val rb = b.await()
        // En Île-de-France l'API officielle suffit ; ailleurs elle ignore les réseaux locaux, on garde donc les deux.
        val all = if (idf && ra?.getOrNull()?.isNotEmpty() == true) ra.getOrThrow() else ra?.getOrNull().orEmpty() + rb.getOrDefault(emptyList())
        if (all.isEmpty()) (rb.exceptionOrNull() ?: ra?.exceptionOrNull())?.let { throw it }
        all.distinctBy { j -> j.legs.filter { !it.kind.street }.map { it.start to it.end } }
            .sortedWith(compareBy<Journey> { it.blocked }.thenBy { it.end }.thenBy { it.duration }).take(8)
    }

    suspend fun bus(from: LatLon, to: LatLon, time: Instant): Journey? =
        Transitous.parsePlan(call(Transitous.planUrl(from, to, time, busOnly = true, pace = Settings.now.options.pace))).filter { j -> j.legs.any { !it.kind.street } }.minByOrNull { it.end }

    /** Refait une étape à pied, à vélo ou en bus, puis recale (ou replanifie) la suite du trajet. */
    suspend fun replaceLeg(journey: Journey, index: Int, by: LegKind): Journey {
        val span = JourneyEditor.span(journey, index)
        val legs = if (by == LegKind.BUS) {
            val (from, to) = ends(journey, span)
            bus(from, to, journey.legs[span.first].start)?.legs ?: throw IOException("Aucun bus ne relie ces deux points")
        } else listOf(street(journey, span, by))
        return splice(journey, span, legs)
    }

    private fun ends(j: Journey, span: IntRange): Pair<LatLon, LatLon> =
        (j.legs[span.first].from.at ?: throw IOException("Départ de l'étape inconnu")) to (j.legs[span.last].to.at ?: throw IOException("Arrivée de l'étape inconnue"))

    /** Plusieurs trajets partagent souvent le même bout de rue : on ne le demande qu'une fois. */
    private val streets = LinkedHashMap<String, Route>()

    private suspend fun street(j: Journey, span: IntRange, by: LegKind): Leg {
        val (from, to) = ends(j, span)
        val options = Settings.now.options
        val key = "%s %.4f %.4f %.4f %.4f %s".format(java.util.Locale.US, by, from.lat, from.lon, to.lat, to.lon, options.pace)
        val r = streets[key] ?: routes(from, to, if (by == LegKind.BIKE) TravelMode.BIKE else TravelMode.WALK, options).first().also {
            if (streets.size > 80) streets.remove(streets.keys.first())
            streets[key] = it
        }
        val first = j.legs[span.first]
        return JourneyEditor.street(by, first.from, j.legs[span.last].to, first.start, Duration.ofSeconds(r.duration.toLong()), r.path.points, r.length)
    }

    private suspend fun splice(journey: Journey, span: IntRange, legs: List<Leg>): Journey {
        val result = JourneyEditor.replace(journey, span, legs)
        val missed = result.missed ?: return result.journey
        // Correspondance manquée : on repart du même quai, à la nouvelle heure.
        val ready = result.journey.legs[missed - 1]
        val from = ready.to.at ?: throw IOException("Quai de correspondance inconnu")
        val end = journey.legs.last().to.at ?: throw IOException("Arrivée inconnue")
        val rest = journeys(from, end, ready.end, arriveBy = false, bike = false).firstOrNull() ?: throw IOException("La suite du trajet n'est plus assurée à cette heure")
        return JourneyEditor.retime(Journey(result.journey.legs.take(missed) + rest.legs, journey.source)).journey
    }

    /** Applique les remplacements des réglages. En cas d'échec ou d'étape trop longue, le trajet garde son bus. */
    suspend fun autoReplace(journey: Journey, rules: SwapRules): Journey {
        var current = journey
        var from = 0
        var changed = false
        for (round in 0 until 6) {
            val (span, by) = JourneyEditor.nextSwap(current, rules, from) ?: break
            from = span.last + 1
            val (a, b) = attempt { ends(current, span) }.getOrNull() ?: continue
            val pace = Settings.now.options.pace
            // À vol d'oiseau déjà trop loin : inutile de demander l'itinéraire.
            if (distance(a, b) / ((if (by == LegKind.BIKE) pace.bike else pace.walk) / 3.6) > rules.limit * 60) continue
            val leg = attempt { street(current, span, by) }.getOrNull() ?: continue
            if (leg.duration.toMinutes() > rules.limit) continue
            current = attempt { splice(current, span, listOf(leg)) }.getOrNull() ?: continue
            changed = true
            from = span.first + 1
        }
        return if (changed) current.copy(before = journey) else journey
    }

    suspend fun stopsAround(at: LatLon): List<StopPlace> = Transitous.parseStops(call(Transitous.stopsUrl(at))).sortedBy { distance(it.at, at) }
    suspend fun findStops(text: String, near: LatLon?): List<StopPlace> = Transitous.parseStops(call(Transitous.stopSearchUrl(text, near)))
    suspend fun departures(stop: String): List<Departure> = Transitous.parseDepartures(call(Transitous.departuresUrl(stop)))
    suspend fun trip(id: String): Journey? = Transitous.parseTrip(call(Transitous.tripUrl(id)))

    suspend fun traffic(api: Navitia): List<LineReport> = api.parseReports(ask(api, api.reportsUrl()))

    /** Par le relais s'il est réglé, sinon directement avec la clé du téléphone. */
    private suspend fun ask(api: Navitia, url: String): String {
        val p = Settings.now
        if (!p.hasRelay) return call(url, header = api.header to if (api === Navitia.PRIM) p.primKey else p.sncfKey)
        val body = call(api.viaRelay(p.relay, url), header = "X-Nova-Passe" to p.relayPass, relay = true)
        if (!body.trimStart().startsWith("{")) throw RelayException("Le relais a renvoyé une page web. Vérifiez son adresse, ou le filtre anti-robots.")
        return body
    }

    /** Un essai de chaque source, pour le bouton des réglages. */
    suspend fun testRelay(): String = listOf("RATP" to Navitia.PRIM, "SNCF" to Navitia.SNCF).map { (name, api) ->
        attempt { traffic(api) }.fold({ "$name : bon" }, { "$name : ${explain(it)}" })
    }.joinToString("\n")

    /** La dernière version publiée sur GitHub, si elle est plus récente. */
    suspend fun update(): Release? = try { Updates.newer(call(Updates.URL), BuildConfig.VERSION_NAME) } catch (e: ApiException) {
        // Sans compte, GitHub n'accepte que quelques dizaines de demandes par heure et par réseau.
        throw if (e.code == 403 || e.code == 429) IOException("GitHub limite les demandes depuis ce réseau. Réessayez dans une heure.") else e
    }

    /** Télécharge un APK et compare son empreinte à celle qu'annonce GitHub. Un fichier déjà bon n'est pas repris. */
    suspend fun download(r: Release, to: File, onProgress: (Float) -> Unit) = withContext(Dispatchers.IO) {
        fun print(f: File): String {
            val d = java.security.MessageDigest.getInstance("SHA-256")
            f.inputStream().use { i -> val b = ByteArray(1 shl 16); while (true) { val n = i.read(b); if (n < 0) break; d.update(b, 0, n) } }
            return d.digest().joinToString("") { "%02x".format(it) }
        }
        val expected = r.sha256 ?: throw IOException("Cette version n'a pas d'empreinte : je ne peux pas la vérifier.")
        if (to.exists() && print(to) == expected) return@withContext
        // Vingt mégaoctets sur un réseau lent dépassent la durée permise aux autres appels.
        val slow = http.newBuilder().callTimeout(0, TimeUnit.SECONDS).build()
        slow.newCall(Request.Builder().url(r.url).build()).execute().use { res ->
            if (!res.isSuccessful) throw ApiException(res.code, "${res.request.url.host} : erreur ${res.code}")
            val total = maxOf(r.size, 1); var done = 0L; var told = 0L
            to.outputStream().use { o -> res.body.byteStream().use { i ->
                val b = ByteArray(1 shl 16)
                while (true) { ensureActive(); val n = i.read(b); if (n < 0) break; o.write(b, 0, n); done += n; if (done - told > total / 100) { told = done; onProgress((done.toFloat() / total).coerceAtMost(1f)) } }
            } }
        }
        if (print(to) != expected) { to.delete(); throw IOException("Le fichier reçu est abîmé. Réessayez.") }
    }

    /** Comme runCatching, sans avaler l'annulation d'une coroutine. */
    suspend fun <T> attempt(block: suspend () -> T): Result<T> = try { Result.success(block()) } catch (e: CancellationException) { throw e } catch (e: Exception) { Result.failure(e) }

    fun explain(e: Throwable): String = when {
        e is ApiException && e.code in listOf(401, 403) -> "Clé d'API refusée. Vérifiez-la dans les réglages."
        e is ApiException && e.code == 429 -> "Trop de demandes d'un coup. Patientez un instant."
        e is ApiException && e.code == 400 -> "Aucun itinéraire possible entre ces points."
        e is ApiException -> "Le service ne répond pas (${e.code})."
        e is java.net.UnknownHostException || e is java.net.ConnectException -> "Pas de réseau."
        e is java.io.InterruptedIOException -> "Le service met trop de temps à répondre."
        else -> e.message ?: "Erreur inconnue."
    }
}
