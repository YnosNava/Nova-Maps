package fr.ynosnava.nova.nav

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import fr.ynosnava.nova.core.Share
import fr.ynosnava.nova.core.Sharing
import fr.ynosnava.nova.data.Repository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.io.IOException

/** Où en est l'envoi : l'heure du dernier réussi, et ce qui coince. */
data class ShareStatus(val sentAt: Long = 0, val problem: String? = null)

/** Le partage de position en cours, un seul à la fois. Il survit à un redémarrage de l'appli. */
object ShareSession {
    private lateinit var app: Context
    private lateinit var store: SharedPreferences
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val current = MutableStateFlow<Share?>(null)
    private val progress = MutableStateFlow(ShareStatus())
    val state: StateFlow<Share?> get() = current
    val status: StateFlow<ShareStatus> get() = progress

    fun init(context: Context) {
        app = context.applicationContext
        store = app.getSharedPreferences("partage", Context.MODE_PRIVATE)
        val s = store.getString("id", null)?.let { Share(it, store.getString("token", "")!!, store.getString("key", "")!!, store.getLong("end", 0), store.getInt("every", 15), store.getBoolean("image", false)) }
        if (s != null && s.end > System.currentTimeMillis()) current.value = s else if (s != null) keep(null)
        erase()
    }

    private fun keep(s: Share?) {
        current.value = s
        store.edit().apply {
            if (s == null) listOf("id", "token", "key", "end", "every", "image").forEach(::remove)
            else { putString("id", s.id); putString("token", s.token); putString("key", s.key); putLong("end", s.end); putInt("every", s.every); putBoolean("image", s.image) }
        }.apply()
    }

    /** À l'ouverture de l'appli : reprend un partage que le système aurait interrompu. */
    fun resume() { if (current.value != null && !ShareService.running && LocationSource.allowed()) runCatching { ShareService.start(app) }.onFailure { Log.w("Nova", "Partage non repris : ${it.message}") } }

    suspend fun start(end: Long, every: Int, image: Boolean) {
        if (!LocationSource.allowed()) throw IOException("Autorisez la position pour la partager.")
        val r = Repository.share("creer", "{\"fin\":${end / 1000}}")
        val s = Share(r.id ?: throw IOException("Le serveur de partage n'est pas prêt."), r.token ?: "", Sharing.newKey(), r.end ?: end, every, image)
        progress.value = ShareStatus()
        keep(s)
        runCatching { ShareService.start(app) }.onFailure { stop(); throw IOException("Android refuse le partage en arrière-plan. Rouvrez Nova-Maps et réessayez.") }
    }

    /** Change la fin, le rythme ou l'image, sans changer le lien. */
    suspend fun change(end: Long, every: Int, image: Boolean) {
        val s = current.value ?: return
        val r = Repository.share("fin", "{\"fin\":${end / 1000}}", s.id, s.token)
        if (r.over) { over(); throw IOException("Ce partage était terminé. Lancez-en un nouveau.") }
        keep(s.copy(end = r.end ?: end, every = every, image = image))
        resume()
    }

    fun stop() {
        val s = current.value ?: return
        // Sans réseau, l'effacement attend : on le retente, et encore à la prochaine ouverture.
        store.edit().putStringSet("erase", store.getStringSet("erase", emptySet())!! + "${s.id} ${s.token} ${s.end}").apply()
        over()
        erase()
    }

    fun over() { keep(null); progress.value = ShareStatus(); ShareService.stop(app) }

    fun sent() { progress.value = ShareStatus(System.currentTimeMillis()) }
    fun failed(why: String) { progress.value = progress.value.copy(problem = why) }

    private fun erase() {
        scope.launch {
            for (wait in listOf(0L, 5_000, 30_000, 120_000, 600_000)) {
                delay(wait)
                val left = store.getStringSet("erase", emptySet())!!
                if (left.isEmpty()) return@launch
                for (line in left) {
                    val (id, token, end) = line.split(' ')
                    // Passé son terme, le serveur l'a effacé de lui-même.
                    if (end.toLong() < System.currentTimeMillis() || Repository.attempt { Repository.share("stop", "", id, token) }.isSuccess) store.edit().putStringSet("erase", store.getStringSet("erase", emptySet())!! - line).apply()
                }
            }
        }
    }
}
