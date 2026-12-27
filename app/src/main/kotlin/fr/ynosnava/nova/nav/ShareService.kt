package fr.ynosnava.nova.nav

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.os.IBinder
import android.os.PowerManager
import android.util.Base64
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import fr.ynosnava.nova.MainActivity
import fr.ynosnava.nova.R
import fr.ynosnava.nova.core.Route
import fr.ynosnava.nova.core.Share
import fr.ynosnava.nova.core.Sharing
import fr.ynosnava.nova.data.Repository
import fr.ynosnava.nova.data.Settings
import fr.ynosnava.nova.map.Cursor
import fr.ynosnava.nova.map.Icons
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayOutputStream
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** Envoie la position au rythme choisi, écran éteint compris, tant qu'un partage est en cours. */
class ShareService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val lock by lazy { getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "nova:partage").apply { setReferenceCounted(false) } }
    private var work: Job? = null
    private var alarm: CompletableDeferred<Unit>? = null
    /** Le fond déjà connu du serveur ; il ne repart que s'il change. */
    private var known: Any? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == STOP) { ShareSession.stop(); stopSelf(); return START_NOT_STICKY }
        if (intent?.action == WAKE && work != null) { hold(60_000); alarm?.complete(Unit); return START_STICKY }
        val s = ShareSession.state.value
        // Android exige une notification, même pour s'arrêter aussitôt.
        val started = runCatching { ServiceCompat.startForeground(this, ID, notification(s), ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION) }
        if (s == null || started.isFailure) { stopSelf(); return START_NOT_STICKY }
        running = true
        if (work == null) work = scope.launch {
            // Un nouveau trajet ou de nouvelles options partent tout de suite, sans attendre le prochain envoi.
            combine(ShareSession.state, NavSession.state.map { it?.route }.distinctUntilChanged()) { share, route -> share to route }.distinctUntilChanged().collectLatest { (share, route) ->
                if (share == null) { stopSelf(); return@collectLatest }
                getSystemService(NotificationManager::class.java).notify(ID, notification(share))
                run(share, route)
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        running = false
        scope.cancel(); LocationSource.stop("share")
        getSystemService(AlarmManager::class.java).cancel(wake())
        if (lock.isHeld) lock.release()
        super.onDestroy()
    }

    private suspend fun run(share: Share, route: Route?) {
        val close = share.every < SLEEP
        if (NavSession.state.value != null && NavSession.state.value?.guidance == null) withTimeoutOrNull(3000) { NavSession.state.first { it == null || it.guidance != null } }
        // Au premier envoi, quelqu'un attend : mieux vaut un point un peu vieux que rien.
        var patience = 6000L
        while (true) {
            val begin = System.currentTimeMillis()
            if (begin >= share.end) { ShareSession.over(); return }
            hold(if (close) share.every * 1000L + 60_000 else 90_000)
            LocationSource.start("share")
            // Un point récent ; à défaut, le dernier connu, dont l'âge part avec lui.
            withTimeoutOrNull(patience) { LocationSource.fix.first { it != null && begin - it.timeMs < 5000 } }
            patience = if (close) 5000 else 45_000
            for (pause in if (close) listOf(0L) else listOf(0L, 8000, 20_000)) { delay(pause); if (send(share, route)) break }
            if (ShareSession.state.value == null) return
            val rest = (minOf(begin + share.every * 1000L, share.end) - System.currentTimeMillis()).coerceAtLeast(1000)
            if (close) delay(rest) else sleep(rest)
        }
    }

    /** Vrai si le serveur a la position. */
    private suspend fun send(share: Share, route: Route?): Boolean {
        val fix = LocationSource.fix.value ?: run { ShareSession.failed("En attente du GPS…"); return false }
        val nav = NavSession.state.value?.takeIf { it.route === route }
        return Repository.attempt {
            val color = Settings.now.arrowColor ?: Icons.skin.route
            val want = listOf(share.id, route, nav?.stops, share.every, share.image && Cursor.has(this, Cursor.SHARE), color)
            if (want != known) {
                val text = withContext(Dispatchers.Default) {
                    val image = if (share.image) Cursor.picture(this@ShareService, Cursor.SHARE, 192)?.let { b -> ByteArrayOutputStream().also { b.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray() } else null
                    Sharing.seal(share.key, Sharing.BACK, Sharing.back(share, route, nav?.destination, nav?.stops.orEmpty(), image?.let { Base64.encodeToString(it, Base64.NO_WRAP) }, false, "#%06x".format(color and 0xFFFFFF)))
                }
                if (Repository.share(Sharing.BACK, text, share.id, share.token).over) { ShareSession.over(); return@attempt }
                known = want
            }
            val message = Sharing.position(fix, nav?.guidance, System.currentTimeMillis())
            if (Repository.share(Sharing.POS, Sharing.seal(share.key, Sharing.POS, message), share.id, share.token).over) { ShareSession.over(); return@attempt }
            ShareSession.sent()
        }.onFailure { ShareSession.failed(Repository.explain(it)) }.isSuccess
    }

    /** Entre deux envois éloignés, tout s'éteint : GPS et processeur. L'alarme réveille le service. */
    private suspend fun sleep(ms: Long) {
        val bell = CompletableDeferred<Unit>().also { alarm = it }
        getSystemService(AlarmManager::class.java).setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, System.currentTimeMillis() + ms, wake())
        LocationSource.stop("share")
        if (lock.isHeld) lock.release()
        bell.await()
    }

    private fun hold(ms: Long) = lock.acquire(ms)
    private fun wake() = PendingIntent.getForegroundService(this, 3, Intent(this, ShareService::class.java).setAction(WAKE), PendingIntent.FLAG_IMMUTABLE)

    private fun notification(s: Share?): Notification {
        getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel(CHANNEL, "Partage de position", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(this, 2, Intent(this, ShareService::class.java).setAction(STOP), PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(this, CHANNEL).setSmallIcon(R.drawable.ic_nav).setContentTitle("Vous partagez votre position").setContentText(s?.let { "Jusqu'à ${until(it.end)}" } ?: "")
            .setContentIntent(open).setOngoing(true).setOnlyAlertOnce(true).setColor(0xFFFB7185.toInt()).setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE).addAction(0, "Arrêter le partage", stop).build()
    }

    companion object {
        private const val ID = 2
        private const val CHANNEL = "share"
        private const val STOP = "stop"
        private const val WAKE = "wake"
        /** À partir de cinq minutes entre deux envois, le téléphone dort dans l'intervalle. */
        private const val SLEEP = 300
        @Volatile var running = false
            private set

        fun start(context: Context) { context.startForegroundService(Intent(context, ShareService::class.java)) }
        fun stop(context: Context) { context.stopService(Intent(context, ShareService::class.java)) }

        /** « 14:32 », ou « mardi 30 décembre à 14:32 » un autre jour. */
        fun until(ms: Long): String {
            val t = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault())
            val today = t.toLocalDate() == java.time.LocalDate.now()
            return (if (today) "" else t.format(DateTimeFormatter.ofPattern("EEEE d MMMM", java.util.Locale.FRANCE)) + " à ") + t.format(DateTimeFormatter.ofPattern("HH:mm"))
        }
    }
}
