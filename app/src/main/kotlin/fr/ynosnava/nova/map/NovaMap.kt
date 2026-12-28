package fr.ynosnava.nova.map

import android.annotation.SuppressLint
import android.content.Context
import android.view.Choreographer
import android.graphics.Color
import fr.ynosnava.nova.core.*
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.ImageContent
import org.maplibre.android.maps.ImageStretches
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapLibreMapOptions
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression.FormatOption
import org.maplibre.android.style.expressions.Expression.eq
import org.maplibre.android.style.expressions.Expression.exponential
import org.maplibre.android.style.expressions.Expression.format
import org.maplibre.android.style.expressions.Expression.formatEntry
import org.maplibre.android.style.expressions.Expression.get
import org.maplibre.android.style.expressions.Expression.has
import org.maplibre.android.style.expressions.Expression.interpolate
import org.maplibre.android.style.expressions.Expression.linear
import org.maplibre.android.style.expressions.Expression.literal
import org.maplibre.android.style.expressions.Expression.neq
import org.maplibre.android.style.expressions.Expression.stop
import org.maplibre.android.style.expressions.Expression.zoom
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory.*
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point

/** Une épingle de la carte. [id] revient au toucher. */
data class Marker(val at: LatLon, val icon: String, val label: String = "", val id: String = "")

/** Vert, jaune, rouge selon le prix ; gris quand la cuve est vide. */
fun tint(l: PriceLevel?, skin: Skin = Icons.skin): Int = when (l) { PriceLevel.LOW -> skin.online; PriceLevel.MID -> skin.road; PriceLevel.HIGH -> skin.offline; null -> skin.muted }
/** Les mêmes, dans une bulle de la carte. */
private fun ink(l: PriceLevel?, skin: Skin = Icons.skin): Int = when (l) { PriceLevel.LOW -> skin.lowInk; PriceLevel.MID -> skin.midInk; PriceLevel.HIGH -> skin.highInk; null -> skin.muted }
private fun tintBack(l: PriceLevel?): Int = when (l) { PriceLevel.LOW -> Icons.skin.lowBack; PriceLevel.MID -> Icons.skin.midBack; PriceLevel.HIGH -> Icons.skin.highBack; null -> Icons.skin.panel }
private fun css(color: Int) = "#%06x".format(color and 0xFFFFFF)

private fun LatLon.lng() = LatLng(lat, lon)
private fun LatLon.point() = Point.fromLngLat(lon, lat)
private fun line(points: List<LatLon>) = LineString.fromLngLats(points.map { it.point() })

/** La carte, commune au téléphone et à l'écran de la voiture. */
@SuppressLint("ViewConstructor")
class NovaMap(private val context: Context, private val carScreen: Boolean) {
    val view: MapView = MapView(context, MapLibreMapOptions.createFromAttributes(context).textureMode(carScreen).attributionEnabled(false).logoEnabled(false).compassEnabled(false)
        .camera(CameraPosition.Builder().target(LatLng(48.856, 2.347)).zoom(10.0).build()))
    var map: MapLibreMap? = null
        private set
    private var style: Style? = null
    private var skin: Skin? = null
    private val dark get() = satellite || skin?.night != false
    private var satellite = false

    /** La caméra suit-elle la position ? */
    var following = true
        private set
    var onFollowChange: (Boolean) -> Unit = {}
    var onMarker: (String) -> Unit = {}
    /** L'utilisateur a bougé la carte lui-même. */
    var onGesture: () -> Unit = {}
    /** Un autre itinéraire touché sur la carte. */
    var onAlternate: (Int) -> Unit = {}
    var onBearing: ((Double) -> Unit)? = null
    var onLongPress: (LatLon) -> Unit = {}
    var onIdle: (LatLon, Double) -> Unit = { _, _ -> }

    private var routes: List<Route> = emptyList()
    private var selected = 0
    private var hazards: List<Hazard> = emptyList()
    private var driven = 0.0
    private var journey: Journey? = null
    private var markers: List<Marker> = emptyList()

    private data class Pose(val at: LatLon, val bearing: Double, val cameraBearing: Double, val zoom: Double, val tilt: Double)
    private var pose: Pose? = null
    private var navigating = false
    /** Ce que la flèche montre à cet instant : tout mouvement repart de là, jamais de son but. */
    private var shown: Pair<LatLon, Double>? = null
    private var lastMove = 0L
    private var pace = 1000.0
    /** Pour les essais : chaque image dessinée. */
    internal var onFrame: ((LatLon) -> Unit)? = null

    init {
        view.onCreate(null); view.onStart(); view.onResume()
        view.getMapAsync { m ->
            map = m
            m.uiSettings.isAttributionEnabled = false
            m.uiSettings.isLogoEnabled = false
            m.uiSettings.isCompassEnabled = false
            m.setMaxPitchPreference(60.0)
            m.addOnCameraMoveStartedListener { reason -> if (reason == MapLibreMap.OnCameraMoveStartedListener.REASON_API_GESTURE) { follow(false); onGesture() } }
            m.addOnCameraMoveListener {
                onBearing?.invoke(m.cameraPosition.bearing)
                // Carte tournée à la main : l'image doit rester dans le sens de la route.
                if (!following && turning && motion == null && kotlin.math.abs(Compass.turn(drawnFor, m.cameraPosition.bearing)) > .5) shown?.let { (p, b) -> puck(p, b) }
            }
            m.addOnCameraIdleListener { m.cameraPosition.target?.let { onIdle(LatLon(it.latitude, it.longitude), m.cameraPosition.zoom) } }
            m.addOnMapLongClickListener { onLongPress(LatLon(it.latitude, it.longitude)); true }
            m.addOnMapClickListener { p ->
                val at = m.projection.toScreenLocation(p)
                val r = 24f
                val hit = m.queryRenderedFeatures(android.graphics.RectF(at.x - r, at.y - r, at.x + r, at.y + r), "markers", "fuel-bubbles", "fuel-dots").firstOrNull { it.hasProperty("id") && it.getStringProperty("id").isNotEmpty() }
                if (hit != null) onMarker(hit.getStringProperty("id"))
                val other = if (hit != null) null else m.queryRenderedFeatures(android.graphics.RectF(at.x - r, at.y - r, at.x + r, at.y + r), "alt-line").firstOrNull()
                if (other != null) onAlternate(other.getNumberProperty("index").toInt())
                hit != null || other != null
            }
            skin?.let { k -> skin = null; setLook(k, satellite) }
        }
    }

    init { if (carScreen) NovaMapDebug.car = this else NovaMapDebug.last = this }

    fun destroy() { if (NovaMapDebug.last === this) NovaMapDebug.last = null; if (NovaMapDebug.car === this) NovaMapDebug.car = null; halt(); view.onPause(); view.onStop(); view.onDestroy(); map = null; style = null }

    fun setLook(value: Skin, photo: Boolean = false) {
        if (skin === value && satellite == photo) return
        skin = value; satellite = photo
        val m = map ?: return
        style = null
        val d = context.resources.displayMetrics.density
        fun px(dp: Int) = (dp * d).toInt()
        Icons.dressed(value) { m.setStyle(
            Style.Builder().fromJson(MapStyle.json(value, photo)).apply {
                // La carte met l'image à l'échelle de sa densité : celle de cet écran-ci, pas du téléphone.
                fun image(id: String, b: android.graphics.Bitmap) { b.density = context.resources.displayMetrics.densityDpi; withImage(id, b) }
                image("arrow", cursor.arrow(context, px(58))); image("dot", cursor.dot(px(30))); image("pin", Icons.pin(px(42)))
                image("toll", Icons.toll(px(30))); image("radar", Icons.radar(px(34))); image("stop", Icons.stop(px(14)))
                for (l in PriceLevel.entries + null) {
                    // Le trait épais désigne la station la moins chère à l'écran.
                    image("bubble-$l", Icons.speech(d, ink(l), tintBack(l))); image("bubble-$l-best", Icons.speech(d, ink(l), tintBack(l), 3f))
                }
                image("place", Icons.bubble(px(34), value.fill)); image("place-on", Icons.bubble(px(44), Icons.OFFLINE))
                fun tag(id: String, line: Int, back: Int = Icons.PANEL) {
                    val t = Icons.tag(d, line, back); val w = t.bitmap.width.toFloat()
                    t.bitmap.density = context.resources.displayMetrics.densityDpi
                    val middle = listOf(ImageStretches(t.edge, w - t.edge))
                    withImage(id, t.bitmap, middle, middle, ImageContent(t.edge * .6f, t.edge * .4f, w - t.edge * .6f, w - t.edge * .4f))
                }
                tag("shield-a", Icons.MOTORWAY); tag("shield-n", Icons.OFFLINE); tag("shield-d", Icons.ROAD)
            },
        ) { s -> Icons.dressed(value) { decorate(s, value) }; style = s; drawRoutes(); drawJourney(); drawMarkers(); drawFuel(); drawRails(); pose?.let { place(it, false) } } }
    }

    private var cursor = Cursor()

    /** Change la flèche sans recharger la carte. */
    fun setCursor(value: Cursor) {
        if (value == cursor) return
        cursor = value
        val s = style ?: return; val d = context.resources.displayMetrics
        Icons.dressed(skin ?: return) {
            for ((id, b) in listOf("arrow" to value.arrow(context, (58 * d.density).toInt()), "dot" to value.dot((30 * d.density).toInt()))) { b.density = d.densityDpi; s.addImage(id, b) }
        }
        s.getLayer("puck")?.setProperties(*stance())
        pose?.let { place(it, false) }
    }

    /** Une image se tient face à vous, sinon la carte inclinée l'écraserait. Elle tourne ou non, au choix. */
    private val upright get() = cursor.image > 0 && !cursor.turns
    /** Une image qui suit la route : on calcule son angle à l'écran. Laissé à la carte inclinée, il serait faux de plusieurs degrés. */
    private val turning get() = cursor.image > 0 && cursor.turns
    private val lean = Lean()
    /** L'orientation de la carte au dernier dessin de l'image. */
    private var drawnFor = 0.0

    private fun puck(p: LatLon, bearing: Double) {
        val cam = map?.cameraPosition?.bearing ?: 0.0
        drawnFor = cam
        val angle = if (upright) 0.0 else if (turning) Compass.turn(cam, bearing) + lean.angle else bearing
        source("puck")?.setGeoJson(Feature.fromGeometry(p.point()).apply { addStringProperty("icon", if (navigating) "arrow" else "dot"); addNumberProperty("bearing", angle) })
        drawnAngle = angle
    }
    /** Pour les essais : l'angle de l'image à l'écran. */
    internal var drawnAngle = 0.0
        private set

    private fun stance() = arrayOf(
        iconRotationAlignment(if (cursor.image > 0) Property.ICON_ROTATION_ALIGNMENT_VIEWPORT else Property.ICON_ROTATION_ALIGNMENT_MAP),
        iconPitchAlignment(if (cursor.image > 0) Property.ICON_PITCH_ALIGNMENT_VIEWPORT else Property.ICON_PITCH_ALIGNMENT_MAP))

    private fun decorate(s: Style, k: Skin) {
        for (id in listOf("rails", "rail-badges", "alt", "route", "zones", "legs", "fuel", "markers", "puck")) s.addSource(GeoJsonSource(id))
        val width = { a: Float, b: Float, c: Float -> interpolate(exponential(1.5f), zoom(), stop(6, a), stop(14, b), stop(18, c)) }
        fun below(l: LineLayer) = if (s.getLayer("shield-a") != null) s.addLayerBelow(l, "shield-a") else s.addLayer(l)
        fun lineLayer(id: String, source: String, color: Int, a: Float, b: Float, c: Float) = LineLayer(id, source).withProperties(
            lineColor(color), lineWidth(width(a, b, c)), lineCap(Property.LINE_CAP_ROUND), lineJoin(Property.LINE_JOIN_ROUND))
        below(LineLayer("rail-casing", "rails").withProperties(lineColor(if (dark) Icons.DARK else Color.WHITE), lineWidth(width(1.6f, 5.5f, 9f)), lineCap(Property.LINE_CAP_ROUND), lineJoin(Property.LINE_JOIN_ROUND)))
        below(LineLayer("rail-lines", "rails").withProperties(lineColor(get("color")), lineWidth(width(1.2f, 3.5f, 6f)), lineCap(Property.LINE_CAP_ROUND), lineJoin(Property.LINE_JOIN_ROUND)))
        // Les autres itinéraires en bleu foncé, cerclés de clair pour ressortir de nuit comme de jour.
        below(lineLayer("alt-casing", "alt", if (satellite) Skin.of(Look.NOVA, true).altCasing else k.altCasing, 4.4f, 9f, 21f))
        below(lineLayer("alt-line", "alt", k.alt, 3f, 7f, 18f))
        below(lineLayer("route-casing", "route", k.routeCasing, 5f, 11f, 26f))
        below(lineLayer("route-line", "route", k.route, 3.4f, 8f, 20f))
        // Bleu de police bordé de blanc : lisible sur le bleu clair du tracé.
        below(lineLayer("zone-casing", "zones", Color.WHITE, 4.6f, 10f, 23f))
        below(lineLayer("zone-line", "zones", Icons.POLICE, 3.2f, 7.4f, 18f))
        below(LineLayer("legs-casing", "legs").withProperties(lineColor(Icons.VOID), lineWidth(width(4f, 9f, 16f)), lineCap(Property.LINE_CAP_ROUND)).withFilter(neq(get("street"), literal(true))))
        below(LineLayer("legs-ride", "legs").withProperties(lineColor(get("color")), lineWidth(width(3f, 6f, 11f)), lineCap(Property.LINE_CAP_ROUND)).withFilter(neq(get("street"), literal(true))))
        below(LineLayer("legs-street", "legs").withProperties(lineColor(get("color")), lineWidth(width(2f, 4.5f, 8f)), lineDasharray(arrayOf(0.6f, 1.4f)), lineCap(Property.LINE_CAP_ROUND)).withFilter(eq(get("street"), literal(true))))
        s.addLayer(SymbolLayer("markers", "markers").withProperties(
            iconImage(get("icon")), iconAllowOverlap(true), iconAnchor(get("anchor")), textField(get("label")), textFont(arrayOf("Noto Sans Bold")), textSize(12f), textColor(k.onFill),
            // Le plus important par-dessus : une étape ne doit pas disparaître sous un péage.
            symbolSortKey(get("rank")), textAllowOverlap(true), iconIgnorePlacement(false)))
        // Les stations : un point toujours visible, et la bulle de prix dès qu'il y a la place.
        s.addLayerBelow(CircleLayer("fuel-dots", "fuel").withProperties(
            circleColor(get("color")), circleStrokeColor(Icons.VOID), circleStrokeWidth(1f),
            circleRadius(interpolate(linear(), zoom(), stop(7, 1.4f), stop(11, 3f), stop(14, 5f)))), "markers")
        s.addLayerBelow(SymbolLayer("fuel-bubbles", "fuel").withProperties(
            iconImage(get("icon")), iconAnchor(Property.ICON_ANCHOR_BOTTOM), textAnchor(Property.TEXT_ANCHOR_CENTER), textOffset(arrayOf(0f, -2.1f)), iconSize(interpolate(linear(), zoom(), stop(6, 0.72f), stop(12, 1f))), symbolSortKey(get("rank")), iconPadding(0f), textPadding(0f),
            textField(format(formatEntry(get("fuel"), FormatOption.formatFontScale(0.72)), formatEntry(literal("\n")), formatEntry(get("label")))),
            textFont(arrayOf("Noto Sans Bold")), textSize(interpolate(linear(), zoom(), stop(6, 9f), stop(12, 12.5f))), textLineHeight(1.0f), textColor(get("color"))).withFilter(has("icon")), "markers")
        s.addLayerBelow(SymbolLayer("rail-badges", "rail-badges").withProperties(iconImage(get("icon")), iconPadding(14f), symbolSortKey(get("rank")),
            iconSize(interpolate(linear(), zoom(), stop(9, 0.7f), stop(13, 1f)))).apply { minZoom = 9f }, "fuel-dots")
        s.addLayer(SymbolLayer("puck", "puck").withProperties(
            iconImage(get("icon")), iconRotate(get("bearing")), iconAllowOverlap(true), iconIgnorePlacement(true), *stance()))
    }

    private fun source(id: String) = style?.getSourceAs<GeoJsonSource>(id)

    // --- Itinéraires ---

    fun setRoutes(list: List<Route>, index: Int, zones: List<Hazard> = emptyList()) {
        if (list === routes && index == selected && zones === hazards) return
        if (list.getOrNull(index) !== routes.getOrNull(selected)) { driven = 0.0; heard = 0.0 }
        routes = list; selected = index; hazards = zones
        drawRoutes(); drawMarkers()
    }

    /** Efface la partie déjà parcourue, par pas de 10 m pour ménager le téléphone. */
    fun setDriven(along: Double) {
        // Un point de retard : la flèche est encore en chemin, le tracé ne doit pas s'effacer devant elle.
        if (along == heard) return
        val late = minOf(heard, along); heard = along
        if (kotlin.math.abs(late - driven) > 10) { driven = late; drawRoutes() }
    }
    private var heard = 0.0

    private fun drawRoutes() {
        val r = routes.getOrNull(selected)
        source("alt")?.setGeoJson(FeatureCollection.fromFeatures(routes.withIndex().filter { it.index != selected }.map { (i, r) -> Feature.fromGeometry(line(r.path.points)).apply { addNumberProperty("index", i) } }))
        val rest = r?.path?.slice(driven, r.length).orEmpty()
        source("route")?.setGeoJson(FeatureCollection.fromFeatures(if (rest.size > 1) listOf(Feature.fromGeometry(line(rest))) else emptyList()))
        source("zones")?.setGeoJson(FeatureCollection.fromFeatures(if (r == null) emptyList() else hazards.filter { it.end > driven }.mapNotNull { h ->
            r.path.slice(maxOf(h.start, driven), h.end).takeIf { it.size > 1 }?.let { Feature.fromGeometry(line(it)) }
        }))
    }

    fun setJourney(value: Journey?) { if (value !== journey) { journey = value; drawJourney(); drawMarkers() } }

    private fun drawJourney() {
        source("legs")?.setGeoJson(FeatureCollection.fromFeatures(journey?.legs.orEmpty().filter { it.shape.size > 1 }.map { l ->
            Feature.fromGeometry(line(l.shape)).apply {
                addBooleanProperty("street", l.kind.street)
                addStringProperty("color", if (l.kind.street) css(if (l.kind == LegKind.BIKE) skin?.online ?: Icons.ONLINE else skin?.route ?: Icons.SIGNAL) else l.color ?: "#8b8fa6")
            }
        }))
    }

    private var fuel: List<FuelPin> = emptyList()
    private var ranges: Map<Fuel, PriceRange> = emptyMap()
    private fun fuelRange(f: Fuel) = ranges[f] ?: f.range
    private var chargeRange = Chargers.RANGE
    fun setFuel(list: List<FuelPin>, custom: Map<Fuel, PriceRange>, charge: PriceRange) { if (list != fuel || custom != ranges || charge != chargeRange) { fuel = list; ranges = custom; chargeRange = charge; drawFuel() } }

    private fun drawFuel() {
        val k = skin ?: return
        source("fuel")?.setGeoJson(FeatureCollection.fromFeatures(fuel.map { p ->
            Feature.fromGeometry(p.station.at.point()).apply {
                addStringProperty("id", "station:" + p.station.id); addStringProperty("fuel", p.fuel?.label?.removePrefix("SP95-") ?: "ÉLEC"); addStringProperty("label", p.label)
                // Une borne sans prix publié : un point violet, sans bulle. Les prix ressortent.
                if (p.fuel == null && p.price == null) { addStringProperty("color", css(Icons.dressed(k) { Icons.CHARGE })); return@apply }
                // La moins chère passe avant toutes les autres quand la place manque.
                addNumberProperty("rank", if (p.cheapest) -1 else p.price ?: 99.0); val l = p.price?.let((p.fuel?.let(::fuelRange) ?: chargeRange)::level)
                addStringProperty("icon", "bubble-$l" + if (p.cheapest) "-best" else ""); addStringProperty("color", css(ink(l, k)))
            }
        }))
    }

    private var tracks: List<Track> = emptyList()
    private var railLines = emptyMap<Boolean, String>()
    private var railBadges = ""

    /** À appeler hors du fil d'affichage : il y a des dizaines de milliers de points. */
    class RailData(val tracks: List<Track>) {
        val lines = mapOf(true to Rails.lines(tracks, true), false to Rails.lines(tracks, false))
        val badges = Rails.badges(tracks)
    }

    fun setRails(data: RailData?) { tracks = data?.tracks.orEmpty(); railLines = data?.lines.orEmpty(); railBadges = data?.badges.orEmpty(); drawRails() }

    private fun drawRails() {
        val s = style ?: return
        val d = context.resources.displayMetrics.density
        for (t in tracks.distinctBy { it.label }) if (s.getImage("ligne-${t.label}") == null) {
            val b = Icons.line(d, t.label, Color.parseColor(t.color), Rails.darkText(t.color), t.family == Track.Family.METRO)
            b.density = context.resources.displayMetrics.densityDpi; s.addImage("ligne-${t.label}", b)
        }
        val none = FeatureCollection.fromFeatures(emptyList<Feature>())
        source("rails")?.let { src -> railLines[dark]?.let(src::setGeoJson) ?: src.setGeoJson(none) }
        source("rail-badges")?.let { src -> if (tracks.isEmpty()) src.setGeoJson(none) else src.setGeoJson(railBadges) }
    }

    /** Le cadre visible entre deux hauteurs d'écran, du coin sud-ouest au coin nord-est. */
    fun area(top: Float = 0f, bottom: Float = view.height.toFloat()): Pair<LatLon, LatLon>? {
        val m = map ?: return null
        if (view.width == 0 || view.height == 0) return null
        val w = view.width.toFloat()
        val c = listOf(0f to top, w to top, 0f to bottom, w to bottom).map { (x, y) -> m.projection.fromScreenLocation(android.graphics.PointF(x, y)) }
        return LatLon(c.minOf { it.latitude }, c.minOf { it.longitude }) to LatLon(c.maxOf { it.latitude }, c.maxOf { it.longitude })
    }

    fun setMarkers(list: List<Marker>) { if (list != markers) { markers = list; drawMarkers() } }

    private fun drawMarkers() {
        val r = routes.getOrNull(selected)
        val own = ArrayList<Marker>()
        if (r != null) {
            own += Marker(r.path.points.last(), "pin")
            r.tolls.forEach { own += Marker(r.path.pointAt(it), "toll") }
            hazards.forEach { own += Marker(r.path.pointAt(it.start), "radar") }
            r.stops.forEachIndexed { i, at -> own += Marker(r.path.pointAt(at), "place", "${i + 1}") }
        }
        journey?.let { j ->
            j.legs.last().to.at?.let { own += Marker(it, "pin") }
            j.legs.filter { !it.kind.street }.forEach { l -> l.from.at?.let { own += Marker(it, "stop") }; l.to.at?.let { own += Marker(it, "stop") } }
        }
        source("markers")?.setGeoJson(FeatureCollection.fromFeatures((own + markers).mapIndexed { i, m ->
            Feature.fromGeometry(m.at.point()).apply {
                addStringProperty("icon", m.icon); addStringProperty("label", m.label); addStringProperty("id", m.id)
                addNumberProperty("rank", i)
                addStringProperty("anchor", if (m.icon == "pin") "bottom" else "center")
            }
        }))
    }

    // --- Position et caméra ---

    fun follow(value: Boolean) {
        if (following == value) return
        following = value
        onFollowChange(value)
        if (value) pose?.let { place(it, true) }
    }

    /** Vrai : la carte tourne avec vous. Faux : le nord reste en haut. */
    var headingUp = false
        private set
    var onOrient: (Boolean) -> Unit = {}
    private var live: Double? = null

    private fun turn(heading: Boolean) { headingUp = heading; if (!heading) live = null; onOrient(heading) }

    /**
     * Un toucher sur la boussole. Carte centrée sur vous : votre direction, puis le nord, tour à tour.
     * Carte déplacée : le nord en haut, sans bouger de là où vous regardez ; « Recentrer » est là pour revenir.
     */
    fun toggleOrientation() {
        val m = map ?: return
        turn(following && !headingUp)
        val p = pose
        if (p != null) pose = aim(p.at, p.bearing, p.zoom)
        if (following && p != null) place(pose!!, true)
        else { if (motion != null && !following) place(pose!!, false); m.animateCamera(CameraUpdateFactory.newCameraPosition(CameraPosition.Builder(m.cameraPosition).bearing(0.0).tilt(0.0).build()), 400) }
    }

    /** L'orientation du téléphone ; elle ne sert qu'hors trajet. */
    fun setHeading(deg: Double) {
        if (!headingUp || navigating) return
        live = deg
        val m = map ?: return
        // Une animation en cours lira aussi la nouvelle valeur, à sa prochaine image.
        if (following && style != null) m.moveCamera(CameraUpdateFactory.bearingTo(deg))
    }

    private fun aim(at: LatLon, b: Double, zoom: Double) = Pose(at, b, if (!headingUp) 0.0 else if (navigating) b else live ?: b, zoom, if (navigating && headingUp) 52.0 else 0.0)

    /** Le zoom choisi au bouton ; null : il suit la vitesse. */
    var fixedZoom: Double? = null

    /** Un cran de zoom. Centré sur vous si la carte vous suit ; sinon sur ce que vous regardez, sans revenir à vous. Rend le niveau à retenir, s'il y en a un. */
    fun stepZoom(by: Double): Double? {
        val p = pose
        if (!following || p == null) { val (x, y) = middle(); zoomAround(by, x, y, 250); return null }
        val z = ((fixedZoom ?: p.zoom) + by).coerceIn(6.0, 19.0)
        fixedZoom = z
        pose = aim(p.at, p.bearing, z).also { place(it, true) }
        return z
    }

    private var held: Double? = null

    /** Deux doigts : le zoom, et rien que lui. La carte ne quitte ni votre position, ni le point entre vos doigts. */
    fun pinch(factor: Double, x: Float, y: Float): Double? {
        val m = map ?: return null
        val by = kotlin.math.ln(factor) / kotlin.math.ln(2.0)
        val p = pose
        if (!following || p == null) { zoomAround(by, x, y); return null }
        val z = (m.cameraPosition.zoom + by).coerceIn(6.0, 19.0)
        fixedZoom = z; held = z; pose = p.copy(zoom = z)
        // En mouvement, la prochaine image le prendra.
        m.moveCamera(CameraUpdateFactory.newCameraPosition(CameraPosition.Builder(m.cameraPosition).zoom(z).build()))
        return z
    }

    private fun zoomAround(by: Double, x: Float, y: Float, ms: Int = 0) {
        val m = map ?: return
        val from = m.cameraPosition
        val z = (from.zoom + by).coerceIn(3.0, 19.0)
        val under = m.projection.fromScreenLocation(android.graphics.PointF(x, y))
        m.moveCamera(CameraUpdateFactory.newCameraPosition(CameraPosition.Builder(from).zoom(z).build()))
        // La perspective demande deux passes pour remettre ce point exactement sous les doigts.
        repeat(2) { val now = m.projection.toScreenLocation(under); m.scrollBy(x - now.x, y - now.y) }
        if (ms > 0) { val goal = m.cameraPosition; m.moveCamera(CameraUpdateFactory.newCameraPosition(from)); m.animateCamera(CameraUpdateFactory.newCameraPosition(goal), ms) }
    }

    /** La place libre sur l'écran de la voiture, et où s'y tenir. */
    private var free: Box? = null
    private var column = 0
    fun setRoom(area: Box, centerX: Int) {
        if (area == free && centerX == column) return
        free = area; column = centerX
        if (following) pose?.let { place(it, true) }
    }
    private fun middle(): Pair<Float, Float> = free?.let { column.toFloat() to (it.top + it.bottom) / 2f } ?: (view.width / 2f to view.height / 2f)

    /** Déplace la flèche (ou le point) et, si on la suit, la caméra avec elle, dans un même mouvement. */
    fun moveTo(at: LatLon, bearing: Double?, speed: Double, navigation: Boolean) {
        val changed = navigation != navigating
        navigating = navigation
        // Un trajet s'ouvre dans le sens de la marche, et se referme nord en haut.
        if (changed) turn(navigation)
        val b = bearing ?: pose?.bearing ?: 0.0
        val z = when { !navigation -> 15.5; speed > 27 -> 15.2; speed > 16 -> 16.0; speed > 8 -> 16.8; else -> 17.4 }
        val old = pose
        val next = aim(at, b, fixedZoom ?: if (carScreen) z - 0.6 else z)
        // La voiture reçoit plusieurs nouvelles par point GPS. Une position inchangée ne doit rien interrompre.
        if (old != null && !changed && next == old) return
        val moved = old == null || old.at != at
        if (moved) {
            // Le rythme réel du GPS : le mouvement dure jusqu'au point suivant, sans pause ni saut.
            val now = System.nanoTime() / 1_000_000
            val gap = now - lastMove
            if (gap in 200..2500) pace += (gap - pace) * .3
            lastMove = now
        }
        pose = next
        place(next, !changed && old != null && distance(old.at, at) < 400, if (moved) (pace * 1.08).toLong() else 500)
    }

    private fun padding(): DoubleArray {
        val h = view.height.toDouble(); val w = view.width.toDouble()
        val f = free
        if (f != null) {
            // La carte se centre au milieu de ce que laissent les marges : on les choisit pour tomber au bon endroit.
            val x = column.toDouble(); val y = f.top + f.height * if (navigating && headingUp) .72 else .5
            return doubleArrayOf(maxOf(0.0, 2 * x - w), maxOf(0.0, 2 * y - h), maxOf(0.0, w - 2 * x), maxOf(0.0, h - 2 * y))
        }
        return when { !navigating || !headingUp -> doubleArrayOf(0.0, 0.0, 0.0, 0.0); carScreen -> doubleArrayOf(w * 0.28, h * 0.42, 0.0, 0.0); else -> doubleArrayOf(0.0, h * 0.45, 0.0, 0.0) }
    }

    private fun place(to: Pose, smooth: Boolean, time: Long = 400) {
        halt()
        val m = map ?: return
        if (style == null) return
        held = null
        val pad = padding()
        fun frame(p: LatLon, bearing: Double, cam: Double, zoom: Double, tilt: Double) {
            shown = p to bearing; onFrame?.invoke(p)
            if (following) m.moveCamera(CameraUpdateFactory.newCameraPosition(CameraPosition.Builder().target(p.lng()).bearing(if (headingUp && !navigating) live ?: cam else cam).zoom(held ?: zoom).tilt(tilt).padding(pad).build()))
            // Après la caméra : l'angle de l'image se mesure sur la carte telle qu'elle est.
            puck(p, bearing)
        }
        if (!smooth) { lean.reset(); frame(to.at, to.bearing, to.cameraBearing, to.zoom, to.tilt); return }
        val (at0, bearing0) = shown ?: (to.at to to.bearing)
        val camera = m.cameraPosition
        val cam0 = camera.bearing; val zoom0 = camera.zoom; val tilt0 = camera.tilt
        fun mid(a: Double, b: Double, t: Double) = (a + Compass.turn(a, b) * t + 360) % 360
        val begin = System.nanoTime()
        var last = 0L
        var heading = bearing0; var clock = begin; var done = false
        // Notre propre horloge : celle d'Android s'arrête quand on désactive les animations du système.
        motion = object : Choreographer.FrameCallback {
            override fun doFrame(ignored: Long) {
                if (motion !== this) return
                val now = System.nanoTime()
                val t = ((now - begin) / 1e6 / time).coerceIn(0.0, 1.0)
                // 30 images par seconde suffisent : la batterie dure plus longtemps.
                if ((t >= 1 && !done) || now - last >= 30_000_000) {
                    if (t >= 1) done = true
                    last = now
                    val p = LatLon(at0.lat + (to.at.lat - at0.lat) * t, at0.lon + (to.at.lon - at0.lon) * t)
                    val b = mid(bearing0, to.bearing, t)
                    if (turning && navigating) { lean.step(Compass.turn(heading, b), ((now - clock) / 1e9).coerceAtMost(.25)); heading = b; clock = now } else lean.reset()
                    frame(p, b, mid(cam0, to.cameraBearing, t), zoom0 + (to.zoom - zoom0) * t, tilt0 + (to.tilt - tilt0) * t)
                }
                // Le virage fini, l'image se redresse avant que tout s'arrête.
                if (t < 1 || kotlin.math.abs(lean.angle) > .4) Choreographer.getInstance().postFrameCallback(this) else motion = null
            }
        }.also { Choreographer.getInstance().postFrameCallback(it) }
    }
    private var motion: Choreographer.FrameCallback? = null
    private fun halt() { motion?.let { Choreographer.getInstance().removeFrameCallback(it) }; motion = null }

    /** Cadre tout un trajet. Les marges sont en pixels. */
    fun fit(points: List<LatLon>, left: Int, top: Int, right: Int, bottom: Int) {
        val m = map ?: return
        if (points.size < 2) return
        follow(false)
        halt()
        val bounds = LatLngBounds.Builder().includes(points.map { it.lng() }).build()
        m.moveCamera(CameraUpdateFactory.newCameraPosition(CameraPosition.Builder(m.cameraPosition).bearing(0.0).tilt(0.0).padding(0.0, 0.0, 0.0, 0.0).build()))
        runCatching { m.animateCamera(CameraUpdateFactory.newLatLngBounds(bounds, left, top, right, bottom), 600) }
    }

    fun center(at: LatLon, zoom: Double = 15.0) { follow(false); map?.animateCamera(CameraUpdateFactory.newLatLngZoom(at.lng(), zoom), 500) }
    fun pan(dx: Float, dy: Float) { follow(false); map?.scrollBy(-dx, -dy) }
}

/** Les cartes du téléphone et de la voiture, pour les essais. */
internal object NovaMapDebug { var last: NovaMap? = null; var car: NovaMap? = null }
