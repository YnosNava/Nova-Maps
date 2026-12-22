package fr.ynosnava.nova.data

import android.content.Context
import android.content.SharedPreferences
import fr.ynosnava.nova.core.Fuel
import fr.ynosnava.nova.core.LatLon
import fr.ynosnava.nova.core.Place
import fr.ynosnava.nova.core.RouteOptions
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

enum class Theme(val label: String) { NIGHT("Nuit"), DAY("Jour"), AUTO("Auto") }

data class Prefs(
    val theme: Theme = Theme.NIGHT,
    val voice: Boolean = false,
    val showFuel: Boolean = true,
    val fuel: Fuel = Fuel.GPL,
    val options: RouteOptions = RouteOptions(),
    val primKey: String = "",
    val sncfKey: String = "",
    /** Adresse et mot de passe du relais personnel ; il remplace les deux clés. */
    val relay: String = "",
    val relayPass: String = "",
    val home: Place? = null,
    val work: Place? = null,
    val recents: List<Place> = emptyList(),
) {
    val hasRelay: Boolean get() = relay.startsWith("https://") && relayPass.isNotBlank()
    val hasPrim: Boolean get() = hasRelay || primKey.isNotBlank()
    val hasSncf: Boolean get() = hasRelay || sncfKey.isNotBlank()
}

/** Tout reste sur le téléphone : ni compte, ni sauvegarde dans un nuage. */
object Settings {
    private lateinit var store: SharedPreferences
    private val flow = MutableStateFlow(Prefs())
    val prefs: StateFlow<Prefs> get() = flow
    val now: Prefs get() = flow.value

    fun init(context: Context) {
        store = context.getSharedPreferences("nova", Context.MODE_PRIVATE)
        fun flag(k: String, d: Boolean) = store.getBoolean(k, d)
        flow.value = Prefs(
            theme = pick(store.getString("theme", null), Theme.NIGHT),
            voice = flag("voice", false),
            showFuel = flag("showFuel", true),
            fuel = pick(store.getString("fuel", null), Fuel.GPL),
            options = RouteOptions(flag("noToll", false), flag("noHighway", false), flag("noFerry", false)),
            primKey = store.getString("prim", "") ?: "",
            sncfKey = store.getString("sncf", "") ?: "",
            relay = store.getString("relay", "") ?: "",
            relayPass = store.getString("relayPass", "") ?: "",
            home = decode(store.getString("home", null)),
            work = decode(store.getString("work", null)),
            recents = store.getString("recents", "")!!.split('\n').mapNotNull(::decode),
        )
    }

    private inline fun <reified T : Enum<T>> pick(name: String?, default: T): T = enumValues<T>().firstOrNull { it.name == name } ?: default

    fun update(change: (Prefs) -> Prefs) {
        val p = change(flow.value)
        flow.value = p
        store.edit().apply {
            putString("theme", p.theme.name); putBoolean("voice", p.voice); putBoolean("showFuel", p.showFuel); putString("fuel", p.fuel.name)
            putBoolean("noToll", p.options.avoidTolls); putBoolean("noHighway", p.options.avoidHighways); putBoolean("noFerry", p.options.avoidFerries)
            putString("prim", p.primKey); putString("sncf", p.sncfKey); putString("relay", p.relay); putString("relayPass", p.relayPass)
            putString("home", p.home?.let(::encode)); putString("work", p.work?.let(::encode))
            putString("recents", p.recents.joinToString("\n", transform = ::encode))
        }.apply()
    }

    fun remember(place: Place) = update { p -> p.copy(recents = (listOf(place) + p.recents.filter { it.name != place.name || it.detail != place.detail }).take(12)) }

    private fun clean(s: String) = s.replace('\t', ' ').replace('\n', ' ')
    private fun encode(p: Place) = "${p.at.lat}\t${p.at.lon}\t${clean(p.name)}\t${clean(p.detail)}"
    private fun decode(s: String?): Place? {
        val c = s?.split('\t') ?: return null
        if (c.size < 4) return null
        return Place(c[2], c[3], LatLon(c[0].toDoubleOrNull() ?: return null, c[1].toDoubleOrNull() ?: return null))
    }
}
