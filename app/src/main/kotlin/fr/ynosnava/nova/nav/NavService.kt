package fr.ynosnava.nova.nav

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import fr.ynosnava.nova.MainActivity
import fr.ynosnava.nova.R
import fr.ynosnava.nova.core.formatDistance
import fr.ynosnava.nova.core.formatDuration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/** Garde le GPS éveillé, écran éteint, tant qu'un trajet est en cours. */
class NavService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var shown = ""

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == STOP) { NavSession.stop(); stopSelf(); return START_NOT_STICKY }
        val started = runCatching { ServiceCompat.startForeground(this, ID, notification("Guidage en cours", ""), ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION) }
        if (started.isFailure) { stopSelf(); return START_NOT_STICKY }
        scope.launch {
            NavSession.state.collect { s ->
                if (s == null) { stopSelf(); return@collect }
                val g = s.guidance ?: return@collect
                val title = g.next?.let { "${formatDistance(g.nextDistance)} · ${it.headline}" } ?: s.destination.name
                val text = "${formatDuration(g.remainingTime)} · ${formatDistance(g.remainingDistance)} · ${s.destination.name}"
                if (title + text != shown) { shown = title + text; getSystemService(NotificationManager::class.java).notify(ID, notification(title, text)) }
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() { scope.cancel(); super.onDestroy() }

    private fun notification(title: String, text: String): Notification {
        getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel(CHANNEL, "Guidage", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(this, 1, Intent(this, NavService::class.java).setAction(STOP), PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(this, CHANNEL).setSmallIcon(R.drawable.ic_nav).setContentTitle(title).setContentText(text)
            .setContentIntent(open).setOngoing(true).setOnlyAlertOnce(true).setColor(fr.ynosnava.nova.map.Icons.skin.fill)
            .setCategory(NotificationCompat.CATEGORY_NAVIGATION).setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .addAction(0, "Arrêter", stop).build()
    }

    companion object {
        private const val ID = 1
        private const val CHANNEL = "nav"
        private const val STOP = "stop"
        fun start(context: Context) { context.startForegroundService(Intent(context, NavService::class.java)) }
        fun stop(context: Context) { context.stopService(Intent(context, NavService::class.java)) }
    }
}
