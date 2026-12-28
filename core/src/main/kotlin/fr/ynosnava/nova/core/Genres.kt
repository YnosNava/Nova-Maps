package fr.ynosnava.nova.core

import java.net.URLEncoder
import java.text.Normalizer
import java.time.LocalDate
import java.time.LocalDateTime
import java.util.Locale

/**
 * Les genres de lieux que l'on cherche autour de soi. Fichier produit par un même tableau que js/genres.js du site.
 * [filters] : la question posée à Overpass (OpenStreetMap). [tags] : la même, plus grossière, pour Photon en secours.
 */
enum class Genre(val label: String, val dense: Boolean, internal val tags: List<String>, internal val filters: List<String>, internal val words: String) {
    RESTAURANT("Restaurants", true, listOf("amenity:restaurant"), listOf("[amenity=restaurant]"), "restaurant resto brasserie pizzeria"),
    FAST("Fast-foods", true, listOf("amenity:fast_food", "amenity:food_court"), listOf("[amenity~\"^(fast_food|food_court)\$\"]"), "fastfood fast-food burger kebab tacos"),
    CAFE("Cafés et bars", true, listOf("amenity:cafe", "amenity:bar", "amenity:pub"), listOf("[amenity~\"^(cafe|bar|pub|biergarten)\$\"]"), "cafe bar pub salon de the"),
    BAKERY("Boulangeries et pâtisseries", true, listOf("shop:bakery", "shop:pastry"), listOf("[shop~\"^(bakery|pastry)\$\"]"), "boulangerie patisserie pain"),
    MARKET("Supermarchés et épiceries", true, listOf("shop:supermarket", "shop:convenience"), listOf("[shop~\"^(supermarket|convenience)\$\"]"), "supermarche epicerie superette hypermarche courses"),
    PHARMACY("Pharmacies", true, listOf("amenity:pharmacy"), listOf("[amenity=pharmacy]"), "pharmacie"),
    HEALTH("Hôpitaux et médecins", false, listOf("amenity:hospital", "amenity:clinic", "amenity:doctors"), listOf("[amenity~\"^(hospital|clinic|doctors)\$\"]"), "hopital medecin clinique urgences docteur"),
    BANK("Banques et distributeurs", true, listOf("amenity:bank", "amenity:atm"), listOf("[amenity~\"^(bank|atm)\$\"]"), "banque distributeur dab retrait"),
    HOTEL("Hôtels et auberges", true, listOf("tourism:hotel", "tourism:hostel", "tourism:motel", "tourism:guest_house"), listOf("[tourism~\"^(hotel|hostel|motel|guest_house)\$\"]"), "hotel auberge motel hebergement chambre d'hotes"),
    PARKING("Parkings", true, listOf("amenity:parking"), listOf("[amenity=parking][access!~\"^(private|no|customers|permit|residents)\$\"][parking!~\"^(street_side|lane)\$\"]"), "parking stationnement"),
    TOILETS("Toilettes", true, listOf("amenity:toilets"), listOf("[amenity=toilets][access!~\"^(private|no|customers)\$\"]"), "toilettes wc sanitaires"),
    MUSEUM("Musées et expositions", false, listOf("tourism:museum", "tourism:gallery", "amenity:arts_centre"), listOf("[tourism~\"^(museum|gallery)\$\"]", "[amenity=arts_centre]"), "musee exposition galerie"),
    CINEMA("Cinémas et théâtres", false, listOf("amenity:cinema", "amenity:theatre"), listOf("[amenity~\"^(cinema|theatre)\$\"]"), "cinema theatre spectacle"),
    POOL("Piscines et centres aquatiques", false, listOf("leisure:sports_centre", "leisure:water_park", "leisure:swimming_pool"), listOf("[leisure=sports_centre][sport~\"swimming\"]", "[leisure=sports_centre][name~\"piscine|aqua|nauti\",i]", "[leisure=water_park]", "[leisure=swimming_pool][name][access!~\"^(private|no|customers)\$\"]", "[amenity=public_bath][leisure!=sauna]"), "piscine aquatique aquaparc aqualudique natation nautique baignade");

    companion object {
        /** « resto », « Piscines », « boulang » : le genre voulu, s'il y en a un. [whole] : le mot entier, pas un début. */
        fun of(text: String, whole: Boolean = false): Genre? {
            val t = plain(text).removeSuffix("s")
            if (t.length < (if (whole) 2 else 4)) return null
            return entries.firstOrNull { g -> g.words.split(' ').any { it.length > 2 && it == t || it == t } } ?: if (whole) null else entries.firstOrNull { g -> g.words.split(' ').any { it.startsWith(t) } }
        }
        private fun plain(s: String) = Normalizer.normalize(s.trim().lowercase(), Normalizer.Form.NFD).replace(Regex("\\p{M}"), "")
    }
}

object Nearby {
    /** Les lieux affichés d'un coup, au plus. */
    const val MOST = 60
    /** Au-delà, le serveur coupe au hasard : on resserre alors le cadre. */
    const val LIMIT = 800

    private fun f(v: Double) = String.format(Locale.US, "%.5f", v)
    private fun url(g: Genre, area: String) = "https://overpass-api.de/api/interpreter?data=" + URLEncoder.encode("[out:json][timeout:20];(" + g.filters.joinToString("") { "nwr$it($area);" } + ");out center tags $LIMIT;", "UTF-8")
    fun inside(g: Genre, south: LatLon, north: LatLon) = url(g, listOf(south.lat, south.lon, north.lat, north.lon).joinToString(",", transform = ::f))
    /** À moins de [meters] de la route. */
    fun along(g: Genre, line: List<LatLon>, meters: Int) = url(g, "around:$meters," + simplify(line, 120.0).joinToString(",") { f(it.lat) + "," + f(it.lon) })
    /** Les rayons essayés tour à tour, jusqu'à trouver assez de lieux. */
    fun reaches(g: Genre): List<Double> = if (g.dense) listOf(500.0, 2000.0, 7000.0, 25_000.0) else listOf(5000.0, 15_000.0, 45_000.0)

    fun backup(g: Genre, at: LatLon, km: Int): String = (if (g != Genre.POOL) "https://photon.komoot.io/reverse?lat=${f(at.lat)}&lon=${f(at.lon)}&lang=fr&limit=50&radius=$km" else Geocoder.areaUrl("piscine", offset(offset(at, km * 1000.0, 180.0), km * 1000.0, 270.0), offset(offset(at, km * 1000.0, 0.0), km * 1000.0, 90.0))) + g.tags.joinToString("") { "&osm_tag=" + URLEncoder.encode(it, "UTF-8") }
    /** Photon ignore quel sport se pratique : pour une piscine, seul le nom le dit. */
    fun keep(g: Genre, list: List<Place>) = if (g != Genre.POOL) list else list.filter { Regex("piscine|aqua|nauti|natat|swim", RegexOption.IGNORE_CASE).containsMatchIn(it.name) }

    fun parse(g: Genre, body: String, now: LocalDateTime): List<Place> {
        val root = fr.ynosnava.nova.core.parse(body)
        val list = root.arr("elements").mapNotNull { e ->
            val t = e.obj("tags") ?: return@mapNotNull null
            val c = e.obj("center") ?: e
            val at = LatLon(c.num("lat") ?: return@mapNotNull null, c.num("lon") ?: return@mapNotNull null)
            val kind = listOf("amenity", "shop", "tourism", "leisure").firstNotNullOfOrNull { t.str(it)?.let(KINDS::get) }
            val named = t.str("name") ?: t.str("brand") ?: t.str("operator").takeIf { g == Genre.BANK }
            val street = listOfNotNull(t.str("addr:housenumber"), t.str("addr:street")).joinToString(" ").takeIf { t.str("addr:street") != null }
            val city = listOfNotNull(t.str("addr:postcode"), t.str("addr:city")).joinToString(" ")
            val note = listOfNotNull(
                kind?.takeIf { named != null && g !in SINGLE && !named.contains(it, true) },
                t.str("cuisine")?.takeIf { g == Genre.RESTAURANT || g == Genre.FAST }?.split(';', ',')?.mapNotNull { CUISINES[it.trim()] }?.distinct()?.take(2)?.joinToString(", ")?.ifBlank { null }?.let { if (g == Genre.RESTAURANT) "Cuisine : $it" else it.replaceFirstChar(Char::uppercase) },
                "Urgences".takeIf { t.str("emergency") == "yes" && g == Genre.HEALTH },
                t.str("fee")?.takeIf { g == Genre.PARKING || g == Genre.TOILETS }?.let { if (it == "no") "Gratuit" else if (it == "yes") "Payant" else null },
                "Accessible en fauteuil".takeIf { t.str("wheelchair") == "yes" && g == Genre.TOILETS },
                t.str("opening_hours")?.let { Hours.say(it, now) },
            ).joinToString(" · ")
            (named != null) to Place(named ?: kind ?: g.label, listOfNotNull(street, city.ifBlank { null }).joinToString(", "), at, note)
        }
        // Un même lieu est souvent dessiné deux fois : le bâtiment et son entrée, le centre et son bassin.
        val out = ArrayList<Place>()
        for ((named, p) in list.sortedByDescending { it.first }) if (out.none { val d = distance(it.at, p.at); d < 80 && it.name.equals(p.name, true) || g == Genre.POOL && d < 200 || !named && d < 40 }) out += p
        return out
    }

    /** Ces genres n'ont qu'une sorte de lieu : la redire n'apprend rien. */
    private val SINGLE = setOf(Genre.RESTAURANT, Genre.FAST, Genre.PHARMACY, Genre.PARKING, Genre.TOILETS)
    private val KINDS = mapOf("bar" to "Bar", "pub" to "Pub", "cafe" to "Café", "biergarten" to "Bar", "bakery" to "Boulangerie", "pastry" to "Pâtisserie", "supermarket" to "Supermarché", "convenience" to "Épicerie", "hospital" to "Hôpital", "clinic" to "Clinique", "doctors" to "Médecin", "bank" to "Banque", "atm" to "Distributeur", "hotel" to "Hôtel", "hostel" to "Auberge", "motel" to "Motel", "guest_house" to "Maison d'hôtes", "museum" to "Musée", "gallery" to "Galerie", "arts_centre" to "Centre d'art", "cinema" to "Cinéma", "theatre" to "Théâtre", "sports_centre" to "Piscine", "swimming_pool" to "Piscine", "water_park" to "Parc aquatique", "public_bath" to "Bains publics", "restaurant" to "Restaurant", "fast_food" to "Fast-food", "food_court" to "Aire de restauration", "pharmacy" to "Pharmacie", "parking" to "Parking", "toilets" to "Toilettes")
    private val CUISINES = mapOf("french" to "française", "italian" to "italienne", "pizza" to "pizza", "japanese" to "japonaise", "sushi" to "sushis", "chinese" to "chinoise", "vietnamese" to "vietnamienne", "thai" to "thaïlandaise", "indian" to "indienne", "lebanese" to "libanaise", "kebab" to "kebab", "burger" to "burgers", "moroccan" to "marocaine", "couscous" to "couscous", "korean" to "coréenne", "mexican" to "mexicaine", "tacos" to "tacos", "greek" to "grecque", "spanish" to "espagnole", "portuguese" to "portugaise", "turkish" to "turque", "asian" to "asiatique", "american" to "américaine", "african" to "africaine", "creole" to "créole", "crepe" to "crêpes", "sandwich" to "sandwichs", "seafood" to "fruits de mer", "fish" to "poisson", "steak_house" to "grillades", "barbecue" to "grillades", "grill" to "grillades", "chicken" to "poulet", "regional" to "régionale", "vegetarian" to "végétarienne", "vegan" to "végane", "salad" to "salades", "ice_cream" to "glaces", "coffee_shop" to "café", "noodle" to "nouilles", "ramen" to "ramen", "poke" to "poke", "bagel" to "bagels")
}

/** Les horaires d'OpenStreetMap, pour les écritures courantes. Devant une écriture inconnue, on se tait. */
object Hours {
    private val DAYS = listOf("Mo", "Tu", "We", "Th", "Fr", "Sa", "Su")
    private val DAY = "(?:Mo|Tu|We|Th|Fr|Sa|Su|PH)"
    private val RULE = Regex("^(?:($DAY(?:\\s*[-,]\\s*$DAY)*)\\s*:?\\s*)?(off|closed|(?:\\d{1,2}:\\d{2}\\s*-\\s*\\d{1,2}:\\d{2})(?:\\s*,\\s*\\d{1,2}:\\d{2}\\s*-\\s*\\d{1,2}:\\d{2})*)$")

    /** Les plages de chaque jour, en minutes ; la huitième ligne, si elle existe, vaut pour les jours fériés. */
    private fun week(text: String): Array<List<IntRange>?>? {
        val out = arrayOfNulls<List<IntRange>>(8)
        val rules = text.replace(Regex("(\\d{2})\\s*,\\s*(?=$DAY)"), "$1;").split(';').map { it.trim() }.filter { it.isNotEmpty() }
        if (rules.isEmpty()) return null
        for (r in rules) {
            if (r == "24/7") { for (i in 0..7) out[i] = listOf(0..1440); continue }
            val m = RULE.find(r) ?: return null
            val spans = if (m.groupValues[2][0].isLetter()) emptyList() else m.groupValues[2].split(',').map { s -> val (a, b) = s.split('-').map { x -> val (h, n) = x.trim().split(':').map(String::toInt); h * 60 + n }; a..(if (b <= a) b + 1440 else b) }
            val on = HashSet<Int>()
            if (m.groupValues[1].isEmpty()) on += 0..6 else for (part in m.groupValues[1].split(',')) {
                val d = part.trim().split('-').map { it.trim() }
                if (d[0] == "PH") { on += 7; continue }
                var i = DAYS.indexOf(d[0]); val end = DAYS.indexOf(d.last()); if (end < 0) return null
                while (true) { on += i; if (i == end) break; i = (i + 1) % 7 }
            }
            // « Mo-Fr 12:00-14:00; Mo-Sa 19:00-22:00 » : midi et soir s'ajoutent. Des plages qui se chevauchent se remplacent.
            for (i in on) out[i] = out[i]?.takeIf { old -> old.isNotEmpty() && spans.isNotEmpty() && old.none { a -> spans.any { b -> a.first < b.last && b.first < a.last } } }?.plus(spans) ?: spans
        }
        return out
    }

    /** « Ouvert jusqu'à 22:30 », « Fermé, ouvre à 19:00 » ; null : on ne sait pas. */
    fun say(text: String, now: LocalDateTime): String? {
        val w = week(text.trim()) ?: return null
        fun of(d: LocalDate): List<IntRange>? = if (Traffic.isHoliday(d)) w[7] else w[d.dayOfWeek.value - 1] ?: emptyList()
        val today = of(now.toLocalDate()) ?: return null
        val t = now.hour * 60 + now.minute
        if (today.any { it.first == 0 && it.last >= 1440 }) return "Ouvert 24 h/24"
        val open = today.firstOrNull { t >= it.first && t < it.last } ?: of(now.toLocalDate().minusDays(1))?.map { it.first - 1440..it.last - 1440 }?.firstOrNull { t < it.last }
        if (open != null) return "Ouvert jusqu'à " + clock(open.last)
        today.filter { it.first > t }.minOfOrNull { it.first }?.let { return "Fermé, ouvre à " + clock(it) }
        return "Fermé"
    }
    private fun clock(m: Int) = "%02d:%02d".format(m / 60 % 24, m % 60)
}
