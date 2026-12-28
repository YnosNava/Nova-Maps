package fr.ynosnava.nova.data

import android.content.Context
import android.content.SharedPreferences
import fr.ynosnava.nova.core.Chargers
import fr.ynosnava.nova.core.Fuel
import fr.ynosnava.nova.core.LatLon
import fr.ynosnava.nova.core.LegKind
import fr.ynosnava.nova.core.Look
import fr.ynosnava.nova.core.CustomColors
import fr.ynosnava.nova.core.Skin
import fr.ynosnava.nova.core.Pace
import fr.ynosnava.nova.core.Place
import fr.ynosnava.nova.core.PriceRange
import fr.ynosnava.nova.core.RouteOptions
import fr.ynosnava.nova.core.SwapRules
import fr.ynosnava.nova.core.TravelMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

enum class Theme(val label: String) { NIGHT("Sombre"), DAY("Clair"), AUTO("Auto") }

data class Prefs(
    /** Les couleurs, puis leur version sombre ou claire. */
    val look: Look = Look.NOVA,
    val theme: Theme = Theme.NIGHT,
    /** Les trois couleurs du thème personnel. */
    val custom: CustomColors = CustomColors(),
    /** La couleur de la flèche ; null : celle du thème. */
    val arrowColor: Int? = null,
    /** Une image importée la remplace ; sa date sert de version. 0 : aucune. */
    val arrowImage: Long = 0,
    /** L'image tourne-t-elle avec la route ? Sinon elle reste droite à l'écran. */
    val arrowTurns: Boolean = true,
    val voice: Boolean = false,
    val showFuel: Boolean = true,
    /** Les calques : lignes de métro et de train, photos aériennes. */
    val showRails: Boolean = false,
    val satellite: Boolean = false,
    /** Chercher une nouvelle version à l'ouverture. */
    val autoUpdate: Boolean = true,
    /** Le zoom fixé sur l'écran de la voiture ; null : automatique. */
    val carZoom: Double? = null,
    val fuels: Set<Fuel> = setOf(Fuel.GPL, Fuel.E10),
    /** Les bornes électriques, et la puissance à partir de laquelle elles comptent. */
    val charge: Boolean = false,
    val chargeMin: Int = 0,
    /** Bon marché et cher, au kWh. */
    val chargeRange: PriceRange = Chargers.RANGE,
    /** Seulement les seuils modifiés ; les autres suivent les valeurs par défaut. */
    val ranges: Map<Fuel, PriceRange> = emptyMap(),
    val options: RouteOptions = RouteOptions(),
    val swaps: SwapRules = SwapRules(),
    /** Le mode ouvert d'abord quand on choisit une destination. */
    val mode: TravelMode = TravelMode.CAR,
    val primKey: String = "",
    val sncfKey: String = "",
    /** Adresse et mot de passe du relais personnel ; il remplace les deux clés. */
    val relay: String = "",
    val relayPass: String = "",
    /** Vos lieux, sous le nom que vous leur donnez. */
    val places: List<Place> = emptyList(),
    val recents: List<Place> = emptyList(),
) {
    fun skin(night: Boolean): Skin = Skin.of(look, night, custom)
    fun range(f: Fuel): PriceRange = ranges[f] ?: f.range
    val hasRelay: Boolean get() = relay.startsWith("https://") && relayPass.isNotBlank()
    val hasPrim: Boolean get() = hasRelay || primKey.isNotBlank()
    val hasSncf: Boolean get() = hasRelay || sncfKey.isNotBlank()
}

/** Les transports qu'un réglage peut remplacer d'office. */
val SWAPPABLE = listOf(LegKind.BUS, LegKind.TRAM, LegKind.METRO)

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
            look = pick(store.getString("look", null), Look.NOVA),
            theme = pick(store.getString("theme", null), Theme.NIGHT),
            custom = CustomColors().let { d -> CustomColors(store.getInt("customLight", d.light), store.getInt("customDark", d.dark), store.getInt("customAccent", d.accent)) },
            arrowColor = if (store.contains("arrowColor")) store.getInt("arrowColor", 0) else null,
            arrowImage = store.getLong("arrowImage", 0),
            arrowTurns = flag("arrowTurns", true),
            voice = flag("voice", false),
            showFuel = flag("showFuel", true),
            showRails = flag("showRails", false),
            satellite = flag("satellite", false),
            autoUpdate = flag("autoUpdate", true),
            carZoom = store.getFloat("carZoom", 0f).toDouble().takeIf { it > 0 },
            fuels = store.getString("fuels", null)?.split(',')?.mapNotNull { n -> Fuel.entries.firstOrNull { it.name == n } }?.toSet() ?: setOf(Fuel.GPL, Fuel.E10),
            charge = flag("charge", false),
            chargeMin = store.getInt("chargeMin", 0),
            chargeRange = store.getString("chargeRange", null)?.split(' ')?.mapNotNull { it.toDoubleOrNull() }?.takeIf { it.size == 2 }?.let { PriceRange(it[0], it[1]) } ?: Chargers.RANGE,
            ranges = Fuel.entries.mapNotNull { f ->
                val c = store.getString("range${f.name}", null)?.split(' ')?.mapNotNull { it.toDoubleOrNull() }
                if (c?.size == 2) f to PriceRange(c[0], c[1]) else null
            }.toMap(),
            options = RouteOptions(flag("noToll", false), flag("noHighway", false), flag("noFerry", false), Pace(store.getFloat("bikePace", 18f).toDouble(), store.getFloat("walkPace", 5f).toDouble())),
            swaps = SwapRules(
                SWAPPABLE.mapNotNull { k -> LegKind.entries.firstOrNull { it.name == store.getString("swap${k.name}", null) }?.let { k to it } }.toMap(),
                store.getInt("longWalk", 0), store.getInt("swapLimit", 30),
            ),
            mode = pick(store.getString("mode", null), TravelMode.CAR),
            primKey = store.getString("prim", "") ?: "",
            sncfKey = store.getString("sncf", "") ?: "",
            relay = store.getString("relay", "") ?: "",
            relayPass = store.getString("relayPass", "") ?: "",
            // Avant la 0.8.2 : une maison et un travail, rien d'autre. Ils deviennent les deux premiers lieux.
            places = store.getString("places", null)?.split('\n')?.mapNotNull(::decode) ?: listOfNotNull(decode(store.getString("home", null)), decode(store.getString("work", null))),
            recents = store.getString("recents", "")!!.split('\n').mapNotNull(::decode),
        )
    }

    private inline fun <reified T : Enum<T>> pick(name: String?, default: T): T = enumValues<T>().firstOrNull { it.name == name } ?: default

    fun update(change: (Prefs) -> Prefs) {
        val p = change(flow.value)
        flow.value = p
        store.edit().apply {
            putString("look", p.look.name); putInt("customLight", p.custom.light); putInt("customDark", p.custom.dark); putInt("customAccent", p.custom.accent); if (p.arrowColor == null) remove("arrowColor") else putInt("arrowColor", p.arrowColor); putLong("arrowImage", p.arrowImage); putBoolean("arrowTurns", p.arrowTurns); putString("theme", p.theme.name); putBoolean("voice", p.voice); putBoolean("showFuel", p.showFuel); putBoolean("showRails", p.showRails); putBoolean("satellite", p.satellite); putBoolean("autoUpdate", p.autoUpdate); putFloat("carZoom", p.carZoom?.toFloat() ?: 0f); putBoolean("charge", p.charge); putInt("chargeMin", p.chargeMin); putString("chargeRange", if (p.chargeRange == Chargers.RANGE) null else "${p.chargeRange.green} ${p.chargeRange.red}"); putString("fuels", p.fuels.joinToString(",") { it.name })
            putBoolean("noToll", p.options.avoidTolls); putBoolean("noHighway", p.options.avoidHighways); putBoolean("noFerry", p.options.avoidFerries)
            Fuel.entries.forEach { f -> putString("range${f.name}", p.ranges[f]?.let { "${it.green} ${it.red}" }) }
            putFloat("bikePace", p.options.pace.bike.toFloat()); putFloat("walkPace", p.options.pace.walk.toFloat())
            SWAPPABLE.forEach { k -> putString("swap${k.name}", p.swaps.swaps[k]?.name) }
            putInt("longWalk", p.swaps.longWalk); putInt("swapLimit", p.swaps.limit); putString("mode", p.mode.name)
            putString("prim", p.primKey); putString("sncf", p.sncfKey); putString("relay", p.relay); putString("relayPass", p.relayPass)
            putString("places", p.places.joinToString("\n", transform = ::encode)); remove("home"); remove("work")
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
