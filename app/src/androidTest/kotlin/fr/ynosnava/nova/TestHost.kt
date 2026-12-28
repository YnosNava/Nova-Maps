package fr.ynosnava.nova

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.res.Configuration
import android.graphics.Rect
import android.location.Location
import android.os.IBinder
import android.view.Surface
import androidx.car.app.AppInfo
import androidx.car.app.CarContext
import androidx.car.app.HandshakeInfo
import androidx.car.app.IAppHost
import androidx.car.app.IAppManager
import androidx.car.app.ICarApp
import androidx.car.app.ICarHost
import androidx.car.app.IOnDoneCallback
import androidx.car.app.ISurfaceCallback
import androidx.car.app.OnDoneCallback
import androidx.car.app.SurfaceContainer
import androidx.car.app.constraints.IConstraintHost
import androidx.car.app.model.Template
import androidx.car.app.model.TemplateWrapper
import androidx.car.app.navigation.INavigationHost
import androidx.car.app.navigation.model.Trip
import androidx.car.app.serialization.Bundleable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Un hôte Android Auto minimal, qui suit le même protocole que fair-auto : liaison, poignée de main, surface, modèles. */
class TestHost(private val context: Context, private val surface: Surface, private val w: Int, private val h: Int, private val dpi: Int) {
    @Volatile var info: AppInfo? = null
    @Volatile var navigating = false
    @Volatile var trip: Trip? = null
    @Volatile private var callback: ISurfaceCallback? = null
    private lateinit var app: ICarApp
    private lateinit var manager: IAppManager

    private fun ask(name: String, send: (IOnDoneCallback) -> Unit): Any? {
        val latch = CountDownLatch(1)
        var value: Any? = null
        var failure: Any? = null
        send(object : IOnDoneCallback.Stub() {
            override fun onSuccess(response: Bundleable?) { value = response?.get(); latch.countDown() }
            override fun onFailure(response: Bundleable?) { failure = response?.get() ?: "sans raison"; latch.countDown() }
        })
        check(latch.await(20, TimeUnit.SECONDS)) { "$name : pas de réponse" }
        (failure as? androidx.car.app.FailureResponse)?.let { error("$name : ${it.stackTrace}") }
        check(failure == null) { "$name : $failure" }
        return value
    }

    private val quiet = object : IOnDoneCallback.Stub() {
        override fun onSuccess(response: Bundleable?) = Unit
        override fun onFailure(response: Bundleable?) { android.util.Log.e("Nova", "hôte : ${(response?.get() as? androidx.car.app.FailureResponse)?.stackTrace}") }
    }

    private val appHost = object : IAppHost.Stub() {
        override fun invalidate() = Unit
        override fun showToast(text: CharSequence?, duration: Int) { android.util.Log.i("Nova", "message : $text") }
        override fun setSurfaceCallback(c: ISurfaceCallback?) { callback = c }
        override fun sendLocation(location: Location?) = Unit
        override fun showAlert(alert: Bundleable?) = Unit
        override fun dismissAlert(alertId: Int) = Unit
        override fun openMicrophone(request: Bundleable?): Bundleable? = null
    }
    private val navHost = object : INavigationHost.Stub() {
        override fun navigationStarted() { navigating = true }
        override fun navigationEnded() { navigating = false }
        override fun updateTrip(t: Bundleable?) { trip = t?.get() as? Trip }
    }
    private val constraints = object : IConstraintHost.Stub() {
        override fun getContentLimit(type: Int) = 6
        override fun isAppDrivenRefreshEnabled() = true
    }
    private val host = object : ICarHost.Stub() {
        override fun getHost(type: String?): IBinder? = when (type) {
            CarContext.APP_SERVICE -> appHost.asBinder(); CarContext.NAVIGATION_SERVICE -> navHost.asBinder(); CarContext.CONSTRAINT_SERVICE -> constraints.asBinder(); else -> null
        }
        override fun startCarApp(intent: Intent?) = Unit
        override fun finish() = Unit
    }

    private val connection = object : ServiceConnection {
        val latch = CountDownLatch(1)
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) { app = ICarApp.Stub.asInterface(service); latch.countDown() }
        override fun onServiceDisconnected(name: ComponentName?) = Unit
    }

    fun connect() {
        val intent = Intent("androidx.car.app.CarAppService").setClassName(context.packageName, "fr.ynosnava.nova.car.NovaCarService")
        check(context.bindService(intent, connection, Context.BIND_AUTO_CREATE)) { "liaison refusée" }
        check(connection.latch.await(20, TimeUnit.SECONDS)) { "service muet" }
        val i = ask("getAppInfo") { app.getAppInfo(it) } as AppInfo
        info = i
        ask("poignée de main") { app.onHandshakeCompleted(Bundleable.create(HandshakeInfo(context.packageName, minOf(8, i.latestCarAppApiLevel))), it) }
        val c = Configuration(context.resources.configuration).apply { densityDpi = dpi; screenWidthDp = w * 160 / dpi; screenHeightDp = h * 160 / dpi; uiMode = Configuration.UI_MODE_TYPE_CAR or Configuration.UI_MODE_NIGHT_YES; orientation = Configuration.ORIENTATION_LANDSCAPE }
        ask("onAppCreate") { app.onAppCreate(host, Intent(Intent.ACTION_MAIN), c, it) }
        ask("onAppStart") { app.onAppStart(it) }
        ask("onAppResume") { app.onAppResume(it) }
        val m = ask("getManager") { app.getManager(CarContext.APP_SERVICE, it) }
        manager = m as? IAppManager ?: IAppManager.Stub.asInterface(m as IBinder)
        val s = checkNotNull(callback) { "l'appli n'a pas demandé de surface" }
        s.onSurfaceAvailable(Bundleable.create(SurfaceContainer(surface, w, h, dpi)), quiet)
        // fair-auto ne couvre que la bande du bas.
        s.onVisibleAreaChanged(Rect(0, 0, w, h - 70), quiet)
    }

    fun template(): Template { val v = ask("getTemplate") { manager.getTemplate(it) }; return (v as? TemplateWrapper)?.template ?: v as Template }
    /** Un écartement de deux doigts, comme fair-auto l'envoie : un glissement, puis un facteur, plusieurs fois. */
    fun pinch(x: Float, y: Float, factor: Float, steps: Int) { repeat(steps) { callback!!.onScroll(9f, -6f, quiet); callback!!.onScale(x, y, factor, quiet); Thread.sleep(16) } }
    fun touch(x: Float, y: Float) { callback!!.onClick(x, y, quiet) }
    fun areas(visible: Rect, stable: Rect) { callback!!.onStableAreaChanged(stable, quiet); callback!!.onVisibleAreaChanged(visible, quiet) }
    fun scroll(dx: Float, dy: Float) { callback!!.onScroll(dx, dy) }
    fun close() { ask("onAppPause") { app.onAppPause(it) }; ask("onAppStop") { app.onAppStop(it) }; context.unbindService(connection) }

    companion object { val DONE = object : OnDoneCallback {} }
}
