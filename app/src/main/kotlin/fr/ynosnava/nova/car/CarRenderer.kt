package fr.ynosnava.nova.car

import android.annotation.SuppressLint
import android.app.Presentation
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.Display
import android.view.View
import android.widget.FrameLayout
import androidx.car.app.AppManager
import androidx.car.app.CarContext
import androidx.car.app.SurfaceCallback
import androidx.car.app.SurfaceContainer
import androidx.core.content.res.ResourcesCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import fr.ynosnava.nova.R
import fr.ynosnava.nova.core.*
import fr.ynosnava.nova.data.Repository
import fr.ynosnava.nova.data.Settings
import fr.ynosnava.nova.map.Icons
import fr.ynosnava.nova.map.NovaMap
import fr.ynosnava.nova.nav.LocationSource
import fr.ynosnava.nova.nav.NavSession
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** Dessine la carte sur l'écran de la voiture : un écran virtuel posé sur la surface que prête l'hôte. */
class CarRenderer(private val carContext: CarContext, lifecycle: Lifecycle) : DefaultLifecycleObserver {
    private var display: VirtualDisplay? = null
    private var stage: Stage? = null
    private var room: CarRoom? = null
    /** Le conducteur a touché la carte. */
    var onTouch: () -> Unit = {}
    private var owner: LifecycleOwner? = null
    var onFollowChange: (Boolean) -> Unit = {}
    val following: Boolean get() = stage?.map?.following ?: true

    /** Les itinéraires proposés, tant qu'aucun n'est choisi. */
    private var preview: Pair<List<Route>, Int>? = null
    private var fuelAt: LatLon? = null
    private var fuelFor: Any? = null
    private var fuelPins: List<FuelPin> = emptyList()

    override fun onCreate(owner: LifecycleOwner) {
        this.owner = owner
        carContext.getCarService(AppManager::class.java).setSurfaceCallback(surface)
        owner.lifecycleScope.launch {
            launch { Settings.prefs.map { listOf(it.look, it.theme, it.custom, fr.ynosnava.nova.map.Cursor(it)) }.distinctUntilChanged().collect { refreshTheme() } }
            // Un réglage de carburant ou de borne se voit tout de suite, même à l'arrêt.
            launch { Settings.prefs.map { listOf(it.showFuel, it.fuels, it.ranges, it.charge, it.chargeMin, it.chargeRange) }.distinctUntilChanged().collect { update() } }
            combine(NavSession.state, NavSession.freeDrive, LocationSource.fix) { _, _, _ -> }.collect { update() }
        }
    }

    override fun onDestroy(owner: LifecycleOwner) = release()

    private fun release() {
        stage?.let { it.map.destroy(); runCatching { it.dismiss() } }; stage = null
        display?.release(); display = null
    }

    private val surface = object : SurfaceCallback {
        override fun onSurfaceAvailable(container: SurfaceContainer) {
            val s = container.surface ?: return
            release()
            runCatching {
                val d = carContext.getSystemService(DisplayManager::class.java).createVirtualDisplay("nova", container.width, container.height, container.dpi, s, DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY)
                display = d
                stage = Stage(carContext, d.display).also {
                    it.show()
                    it.map.onFollowChange = { f -> onFollowChange(f) }
                }
                room = CarRoom(container.width, container.height, container.dpi / 160f)
                arrange()
                refreshTheme()
                update()
            }.onFailure { Log.e("Nova", "Carte impossible sur l'écran de la voiture", it); release() }
        }

        override fun onVisibleAreaChanged(area: Rect) { room?.set(visible = area.box()); arrange() }
        override fun onStableAreaChanged(area: Rect) { room?.set(stable = area.box()); arrange() }
        override fun onClick(x: Float, y: Float) = onTouch()
        override fun onSurfaceDestroyed(container: SurfaceContainer) = release()
        override fun onScroll(dx: Float, dy: Float) {
            val now = SystemClock.uptimeMillis()
            // Deux doigts qui s'écartent glissent toujours un peu : pendant un zoom, la carte ne bouge pas.
            if (now - pinchedAt < 300) return
            slideX += dx; slideY += dy
            if (now - slidAt < 300) slide() else if (waiting == null) waiting = Runnable { waiting = null; slide() }.also { hand.postDelayed(it, 60) }
        }
        override fun onFling(vx: Float, vy: Float) = Unit
        override fun onScale(x: Float, y: Float, factor: Float) {
            if (factor <= 0) return
            pinchedAt = SystemClock.uptimeMillis(); slidAt = 0
            waiting?.let(hand::removeCallbacks); waiting = null; slideX = 0f; slideY = 0f
            stage?.map?.pinch(factor.toDouble(), x, y)?.let(::keepZoom)
            onTouch()
        }
    }

    // Un geste d'un doigt attend un instant de savoir si un second se pose.
    private val hand = Handler(Looper.getMainLooper())
    private var waiting: Runnable? = null
    private var slideX = 0f
    private var slideY = 0f
    private var slidAt = 0L
    private var pinchedAt = 0L
    private fun slide() { slidAt = SystemClock.uptimeMillis(); val x = slideX; val y = slideY; slideX = 0f; slideY = 0f; stage?.map?.pan(x, y); onTouch() }

    private fun Rect.box() = Box(left, top, right, bottom)
    /** Un lecteur s'ouvre, une carte se ferme : votre position et les compteurs se replacent. */
    private fun arrange() { val r = room ?: return; stage?.let { it.map.setRoom(r.area, r.centerX); it.hud.room = r; it.hud.invalidate() } }

    // Après [surface] : l'inscription appelle onCreate sur-le-champ, qui en a besoin.
    init { lifecycle.addObserver(this) }

    /** La voiture a son propre jour et sa propre nuit, indépendants du téléphone. */
    private var skin = Skin.of(Look.NOVA, true)

    fun refreshTheme() {
        val night = when (Settings.now.theme) { fr.ynosnava.nova.data.Theme.DAY -> false; fr.ynosnava.nova.data.Theme.NIGHT -> true; else -> carContext.isDarkMode }
        skin = Settings.now.skin(night)
        stage?.let { it.map.setCursor(fr.ynosnava.nova.map.Cursor(Settings.now)); it.map.setLook(skin); it.hud.skin = skin; it.hud.invalidate() }
    }

    fun recenter() { stage?.map?.follow(true) }
    fun zoom(by: Double) { stage?.map?.stepZoom(by)?.let(::keepZoom) }

    /** Le niveau choisi tient tout le trajet, et les suivants. Écrit une fois le geste fini. */
    private var zoomKept: Double? = null
    private val saveZoom = Runnable { zoomKept?.let { z -> Settings.update { it.copy(carZoom = z) } }; zoomKept = null }
    private fun keepZoom(z: Double) { zoomKept = z; hand.removeCallbacks(saveZoom); hand.postDelayed(saveZoom, 400) }

    fun showPreview(routes: List<Route>, index: Int) {
        preview = routes to index
        update()
        val st = stage ?: return
        val w = st.map.view.width
        val h = st.map.view.height
        val a = room?.area?.takeIf { it.width < w || it.height < h } ?: Box((w * .4).toInt(), 0, w, h)
        // Un écran étroit garde de petites marges, sinon il ne resterait rien pour le trajet.
        val m = minOf(45, a.width / 8)
        routes.getOrNull(index)?.let { st.map.fit(it.path.points, a.left + m, a.top + 50, w - a.right + m, h - a.bottom + 50) }
    }

    fun endPreview() { if (preview != null) { preview = null; update(); recenter() } }

    private fun update() {
        val st = stage ?: return
        val s = NavSession.state.value
        val fix = LocationSource.fix.value
        val g = s?.guidance
        val p = preview
        st.map.fixedZoom = zoomKept ?: Settings.now.carZoom
        if (p != null) st.map.setRoutes(p.first, p.second) else if (s != null) st.map.setRoutes(listOf(s.route), 0, s.hazards) else st.map.setRoutes(emptyList(), 0)
        if (g != null && fix != null) { st.map.moveTo(g.position, g.bearing, fix.speed, true); if (p == null) st.map.setDriven(g.along) }
        else if (fix != null) st.map.moveTo(fix.at, fix.bearing, fix.speed, fix.speed > 3)
        st.hud.set(s?.let { it.speed } ?: fix?.speed ?: 0.0, g?.limit ?: if (s == null) NavSession.freeDrive.value.limit else 0,
            if (g != null) g.hazard else if (s == null && NavSession.freeDrive.value.inZone) 0.0 else null,
            g?.nextToll?.takeIf { it < 3000 })
        fuel(fix)
    }

    private fun fuel(fix: Fix?) {
        val prefs = Settings.now
        val mode = NavSession.state.value?.route?.mode ?: TravelMode.CAR
        if (!prefs.showFuel || fix == null || mode != TravelMode.CAR) { stage?.map?.setFuel(emptyList(), prefs.ranges, prefs.chargeRange); return }
        stage?.map?.setFuel(fuelPins, prefs.ranges, prefs.chargeRange)
        val wanted = Triple(prefs.fuels, prefs.charge, prefs.chargeMin)
        if (fuelFor == wanted && fuelAt?.let { distance(it, fix.at) < 4000 } == true) return
        fuelAt = fix.at; fuelFor = wanted
        owner?.lifecycleScope?.launch {
            fun corner(m: Double, side: Double) = offset(offset(fix.at, m, 90 + side), m, 180 + side)
            val pumps = Repository.attempt { Repository.stations() }.map { Fuels.pins(it, prefs.fuels, corner(25_000.0, 90.0), corner(25_000.0, -90.0)) }
            val plugs = if (prefs.charge) Repository.attempt { Repository.chargers() }.map { Chargers.pins(it, prefs.chargeMin, corner(12_000.0, 90.0), corner(12_000.0, -90.0)) } else Result.success(emptyList())
            if (fuelFor != wanted) return@launch
            fuelPins = pumps.getOrDefault(emptyList()) + plugs.getOrDefault(emptyList())
            stage?.map?.setFuel(fuelPins, prefs.ranges, prefs.chargeRange)
            if (pumps.isFailure || plugs.isFailure) fuelAt = null
        }
    }

    private inner class Stage(context: Context, display: Display) : Presentation(context, display) {
        val map = NovaMap(this.context, carScreen = true)
        val hud = Hud(this.context)
        override fun onCreate(savedInstanceState: Bundle?) {
            super.onCreate(savedInstanceState)
            setContentView(FrameLayout(context).apply { setBackgroundColor(Icons.VOID); addView(map.view); addView(hud) })
        }
    }
}

/** Ce que l'hôte ne sait pas montrer : limitation, vitesse, zone radar, péage. */
@SuppressLint("ViewConstructor")
private class Hud(context: Context) : View(context) {
    var room: CarRoom? = null
    private var kmh = 0
    private var limit = 0
    private var hazard: String? = null
    private var toll: String? = null
    private val dp = resources.displayMetrics.density
    private val bold = ResourcesCompat.getFont(context, R.font.inter_semibold)
    private val sans = ResourcesCompat.getFont(context, R.font.inter_semibold)
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG)

    fun set(speed: Double, limit: Int, hazard: Double?, toll: Double?) {
        val k = (speed * 3.6).roundToInt()
        val h = hazard?.let { if (it > 0) formatDistance(it) else "En cours" }
        val t = toll?.let { "Péage · ${formatDistance(it)}" }
        if (k == kmh && limit == this.limit && h == this.hazard && t == this.toll) return
        kmh = k; this.limit = limit; this.hazard = h; this.toll = t
        invalidate()
    }

    private fun text(size: Float, color: Int, face: android.graphics.Typeface?, align: Paint.Align = Paint.Align.CENTER) = ink.apply { style = Paint.Style.FILL; textSize = size * dp; this.color = color; typeface = face; textAlign = align }
    private fun fill(color: Int) = ink.apply { style = Paint.Style.FILL; this.color = color }
    private fun line(color: Int, w: Float) = ink.apply { style = Paint.Style.STROKE; this.color = color; strokeWidth = w * dp }
    private fun baseline(cy: Float) = cy - (ink.ascent() + ink.descent()) / 2

    var skin = Skin.of(Look.NOVA, true)
    override fun onDraw(canvas: Canvas) = Icons.dressed(skin) { paint(canvas) }

    private fun paint(canvas: Canvas) {
        val a = room?.area ?: Box(0, 0, width, height)
        val narrow = room?.narrow == true
        val right = (room?.gauges ?: a.right) - 14 * dp
        val bottom = a.bottom - 14 * dp
        // Vitesse, et la limitation juste au-dessus.
        val w = 70 * dp
        val box = RectF(right - w, bottom - 56 * dp, right, bottom)
        val over = limit > 0 && kmh > limit + 2
        canvas.drawRoundRect(box, 12 * dp, 12 * dp, fill(if (over) skin.over else Icons.PANEL))
        canvas.drawRoundRect(box, 12 * dp, 12 * dp, line(if (over) Icons.OFFLINE else (if (skin.light) 0x3D000000 else 0x2EFFFFFF), 1f))
        text(26f, if (over) Icons.OFFLINE else Icons.TEXT, bold); canvas.drawText("$kmh", box.centerX(), baseline(box.top + 23 * dp), ink)
        text(10f, skin.muted, sans); canvas.drawText("km/h", box.centerX(), baseline(box.bottom - 12 * dp), ink)
        if (limit > 0) {
            val r = 29 * dp
            val cy = box.top - 7 * dp - r
            canvas.drawCircle(box.centerX(), cy, r, fill(Icons.PANEL))
            canvas.drawCircle(box.centerX(), cy, r - 1.75f * dp, line(Icons.OFFLINE, 3.5f))
            text(if (limit > 99) 19f else 23f, Icons.TEXT, bold); canvas.drawText("$limit", box.centerX(), baseline(cy), ink)
        }
        // Sous la barre de boutons de l'hôte, à droite : zone radar, péage. À l'étroit, entre la carte de guidage et les boutons.
        val edge = if (narrow) a.right - 4 * dp else right
        var top = a.top + (if (narrow) 12 else 76) * dp
        hazard?.let { top = radar(canvas, it, edge, top) + 8 * dp }
        toll?.let { strip(canvas, if (narrow) it.substringAfter("· ") else it, Icons.TEXT, edge, top) }
    }

    private val logo by lazy { Icons.radar((26 * dp).toInt()) }
    private fun radar(c: Canvas, s: String, right: Float, top: Float): Float {
        text(15f, Icons.TEXT, bold)
        val w = ink.measureText(s) + 52 * dp
        val b = RectF(right - w, top, right, top + 36 * dp)
        c.drawRoundRect(b, 8 * dp, 8 * dp, fill(Icons.PANEL)); c.drawRoundRect(b, 8 * dp, 8 * dp, line(skin.police, 1.2f))
        c.drawBitmap(logo, b.left + 6 * dp, b.centerY() - 13 * dp, null)
        text(15f, Icons.TEXT, bold, Paint.Align.RIGHT); c.drawText(s, right - 12 * dp, baseline(b.centerY()), ink)
        return b.bottom
    }

    private fun strip(c: Canvas, s: String, color: Int, right: Float, top: Float): Float {
        text(15f, color, sans)
        val w = ink.measureText(s) + 24 * dp
        val b = RectF(right - w, top, right, top + 34 * dp)
        c.drawRoundRect(b, 8 * dp, 8 * dp, fill(Icons.PANEL)); c.drawRoundRect(b, 8 * dp, 8 * dp, line(color and 0xFFFFFF or (0xB0 shl 24), 1.2f))
        text(15f, color, sans); c.drawText(s, b.centerX(), baseline(b.centerY()), ink)
        return b.bottom
    }
}
