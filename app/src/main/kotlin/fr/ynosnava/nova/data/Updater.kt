package fr.ynosnava.nova.data

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.util.Log
import fr.ynosnava.nova.BuildConfig
import fr.ynosnava.nova.core.Release
import fr.ynosnava.nova.nav.LocationSource
import fr.ynosnava.nova.nav.NavSession
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** Cherche, télécharge, vérifie et installe les nouvelles versions, sans quitter l'appli. */
object Updater {
    sealed interface State {
        data object Idle : State
        data object Checking : State
        data object Latest : State
        data class Available(val release: Release) : State
        data class Downloading(val release: Release, val progress: Float) : State
        /** L'APK est vérifié ; Android attend l'autorisation, ou votre accord. */
        data class Ready(val release: Release, val apk: File, val note: String = "") : State
        data class Installing(val release: Release) : State
        data class Failed(val message: String, val release: Release?) : State
    }

    private lateinit var app: Context
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val flow = MutableStateFlow<State>(State.Idle)
    val state: StateFlow<State> get() = flow
    private var job: Job? = null
    private var waiting = false
    private var asked = 0L

    fun init(context: Context) { app = context.applicationContext }

    private val folder get() = File(app.cacheDir, "maj")

    /** À l'ouverture : discret, et au plus deux fois par jour. */
    fun checkQuietly() {
        if (!Settings.now.autoUpdate || flow.value !is State.Idle && flow.value !is State.Latest || System.currentTimeMillis() - asked < 12 * 3_600_000) return
        check(quiet = true)
    }

    fun check(quiet: Boolean = false) {
        if (job?.isActive == true) return
        if (!quiet) flow.value = State.Checking
        job = scope.launch {
            Repository.attempt { Repository.update() }.onSuccess { r ->
                asked = System.currentTimeMillis()
                flow.value = if (r != null) State.Available(r) else if (quiet) State.Idle else State.Latest
            }.onFailure { if (!quiet) flow.value = State.Failed(Repository.explain(it), null) }
        }
    }

    fun download(r: Release) {
        if (job?.isActive == true) return
        flow.value = State.Downloading(r, 0f)
        job = scope.launch {
            val apk = File(folder, "nova-maps-${r.tag.filter { it.isLetterOrDigit() || it in ".-" }}.apk")
            Repository.attempt {
                withContext(Dispatchers.IO) { folder.mkdirs(); folder.listFiles()?.forEach { if (it != apk) it.delete() } }
                Repository.download(r, apk) { p -> flow.value = State.Downloading(r, p) }
            }.onSuccess { flow.value = State.Ready(r, apk); install() }
                .onFailure { flow.value = State.Failed(Repository.explain(it), r) }
        }
    }

    /** Remet l'APK à Android. La première fois, il faut autoriser l'appli à en installer. */
    fun install() {
        val s = flow.value as? State.Ready ?: return
        // L'installation ferme l'appli : jamais au milieu d'un trajet.
        if (NavSession.state.value != null || LocationSource.usedBy("car")) { flow.value = s.copy(note = "Terminez d'abord le trajet, ou débranchez la voiture : l'installation ferme l'application."); return }
        if (!app.packageManager.canRequestPackageInstalls()) {
            waiting = true
            flow.value = s.copy(note = "Autorisez Nova-Maps à installer des applications, puis revenez ici.")
            app.startActivity(Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${app.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return
        }
        pending = s
        flow.value = State.Installing(s.release)
        scope.launch { Repository.attempt { withContext(Dispatchers.IO) { commit(s.apk) } }.onFailure { Log.w("Nova", "installation", it); flow.value = s.copy(note = "Android n'a pas pu lancer l'installation. Réessayez.") } }
    }
    private var pending: State.Ready? = null

    /** Au retour des réglages d'Android, l'installation reprend seule. */
    fun resume() { if (waiting && app.packageManager.canRequestPackageInstalls()) { waiting = false; install() } }

    /** Pour les essais : une version trouvée autrement. */
    internal fun offer(r: Release) { flow.value = State.Available(r) }

    /** Pour les essais : installer un APK déjà sur l'appareil. */
    internal fun installFile(r: Release, apk: File) { flow.value = State.Ready(r, apk); install() }

    private fun commit(apk: File) {
        val installer = app.packageManager.packageInstaller
        installer.mySessions.forEach { runCatching { installer.abandonSession(it.sessionId) } }
        val p = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        p.setAppPackageName(app.packageName); p.setSize(apk.length())
        if (Build.VERSION.SDK_INT >= 31) p.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        val id = installer.createSession(p)
        installer.openSession(id).use { s ->
            s.openWrite("nova-maps.apk", 0, apk.length()).use { out -> apk.inputStream().use { it.copyTo(out) }; s.fsync(out) }
            // Modifiable : Android y ajoute le résultat.
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
            s.commit(PendingIntent.getBroadcast(app, id, Intent(app, UpdateReceiver::class.java), flags).intentSender)
        }
    }

    internal fun onStatus(intent: Intent) {
        val back = pending
        when (val code = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION") val screen = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT) ?: return
                app.startActivity(screen.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
            PackageInstaller.STATUS_SUCCESS -> Unit
            else -> {
                Log.w("Nova", "installation refusée : $code ${intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)}")
                val note = when (code) {
                    PackageInstaller.STATUS_FAILURE_ABORTED -> "Installation annulée."
                    PackageInstaller.STATUS_FAILURE_STORAGE -> "Pas assez de place sur le téléphone."
                    PackageInstaller.STATUS_FAILURE_CONFLICT, PackageInstaller.STATUS_FAILURE_INCOMPATIBLE -> "Android refuse cette version : elle n'est pas signée par la même clé, ou ne convient pas à ce téléphone."
                    else -> "Android a refusé l'installation."
                }
                flow.value = back?.copy(note = note) ?: State.Failed(note, null)
            }
        }
    }

    /** Après une mise à jour, l'APK téléchargé ne sert plus. */
    fun clean() { scope.launch(Dispatchers.IO) { folder.listFiles()?.forEach { if (BuildConfig.VERSION_NAME in it.name) it.delete() } } }
}

/** Les réponses de l'installateur d'Android. */
class UpdateReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) = Updater.onStatus(intent)
}
