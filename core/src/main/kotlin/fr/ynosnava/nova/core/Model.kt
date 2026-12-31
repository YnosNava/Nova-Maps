package fr.ynosnava.nova.core

enum class TravelMode(val label: String, val costing: String) {
    CAR("Voiture", "auto"),
    BIKE("Vélo", "bicycle"),
    WALK("À pied", "pedestrian"),
    TRANSIT("Transports", ""),
}

/** [note] : de quoi choisir parmi des résultats (cuisine, horaires). Elle ne se garde pas. */
data class Place(val name: String, val detail: String, val at: LatLon, val note: String = "") {
    /** Tout ce qui le situe, sur une ligne. */
    val address: String get() = if (detail.endsWith(name)) detail else listOf(name, detail).filter { it.isNotBlank() }.joinToString(", ")
}

data class RouteOptions(
    val avoidTolls: Boolean = false,
    val avoidHighways: Boolean = false,
    val avoidFerries: Boolean = false,
    val pace: Pace = Pace(),
)

/** L'allure de chacun, en km/h. Elle change les durées, et donc les correspondances. */
data class Pace(val bike: Double = 18.0, val walk: Double = 5.0)

enum class Turn {
    DEPART, STRAIGHT, SLIGHT_LEFT, LEFT, SHARP_LEFT, UTURN, SLIGHT_RIGHT, RIGHT, SHARP_RIGHT,
    FORK_LEFT, FORK_RIGHT, EXIT_LEFT, EXIT_RIGHT, MERGE, ROUNDABOUT, FERRY, ARRIVE,
}

enum class LaneArrow { LEFT, SLIGHT_LEFT, SHARP_LEFT, STRAIGHT, SLIGHT_RIGHT, RIGHT, SHARP_RIGHT, UTURN }

/** Une voie : ses flèches peintes au sol, et si elle mène où l'on va. */
data class Lane(val arrows: List<LaneArrow>, val good: Boolean, val use: LaneArrow?)

/** Les voies à un endroit précis du tracé. */
data class LaneGroup(val along: Double, val lanes: List<Lane>)

/** Le panneau directionnel : « A 6 » + « Lyon, Évry », et le numéro de sortie. */
data class Sign(val refs: List<String>, val towards: List<String>, val exit: String?) {
    val isMotorway: Boolean get() = refs.any { it.matches(Regex("A ?\\d.*")) }
    val text: String get() = listOf(refs.joinToString(" / "), towards.take(3).joinToString(", ")).filter { it.isNotBlank() }.joinToString(" · ")
}

data class Step(
    val turn: Turn,
    val roundaboutExit: Int?,
    val instruction: String,
    val road: String,
    val ref: String,
    val sign: Sign?,
    /** Distance du début de l'étape le long du tracé, en mètres. */
    val along: Double,
    val length: Double,
    val duration: Double,
    /** Le dessin du rond-point, quand le tracé le permet. */
    val ring: Ring? = null,
) {
    /** Le même bandeau sur une seule ligne, là où la place manque. */
    fun brief(most: Int): String {
        val s = sign ?: return headline
        val refs = s.refs.joinToString(" / ")
        return (s.towards.size.coerceAtMost(3) downTo 0).map { n -> listOf(refs, s.towards.take(n).joinToString(", ")).filter { it.isNotBlank() }.joinToString(" · ") }
            .filter { it.isNotBlank() }.let { l -> l.firstOrNull { it.length <= most } ?: l.lastOrNull() } ?: headline
    }

    /** Ce qu'on lit sur le bandeau : le panneau d'abord, puis la rue. */
    val headline: String
        get() = sign?.text?.takeIf { it.isNotBlank() }
            ?: listOf(ref.substringBefore(";").trim(), road).filter { it.isNotBlank() }.distinct().joinToString(" · ")
                .ifBlank { instruction }
}

data class Route(
    val mode: TravelMode,
    val path: Path,
    val steps: List<Step>,
    val duration: Double,
    /** Limitation de chaque segment, 0 = inconnue. */
    val limits: IntArray,
    val lanes: List<LaneGroup>,
    val tolls: List<Double>,
    val hasTollRoad: Boolean,
    val hasMotorway: Boolean,
    val hasFerry: Boolean,
    /** Où se trouvent les étapes, le long du tracé. */
    val stops: List<Double> = emptyList(),
    /** Les durées du serveur, étape par étape, avant le trafic habituel ; null : pas encore ajustées. */
    val base: List<Double>? = null,
    /** Les secondes dues au trafic, et l'incertitude sur le total. */
    val jam: Double = 0.0,
    val margin: Double = 0.0,
    /** L'heure de départ comptée, en millisecondes. */
    val start: Long = 0,
) {
    val length: Double get() = path.length
    val via: String
        get() {
            val by = steps.groupBy { it.ref.substringBefore(";").trim().ifBlank { it.road } }.filterKeys { it.isNotBlank() }
                .mapValues { (_, s) -> s.sumOf { it.length } }.entries.sortedByDescending { it.value }
            return by.take(2).filterIndexed { i, e -> i == 0 || e.value > length * .12 }.joinToString(" et ") { it.key }
        }
    /** Le nom des étapes à la place de leur rue, sur le bandeau. */
    fun named(names: List<String>): Route {
        var n = 0
        return if (stops.isEmpty()) this else copy(steps = steps.mapIndexed { i, s -> if (s.turn == Turn.ARRIVE && i < steps.lastIndex) s.copy(road = names.getOrNull(n++) ?: s.road, ref = "", sign = null) else s })
    }

    /** Ce tracé suit-il [other] presque partout ? */
    fun follows(other: Route): Boolean {
        val n = 40
        return (0..n).count { (other.path.project(path.pointAt(length * it / n))?.offset ?: 1e9) < 60 } >= n - 1
    }

    fun limitAt(along: Double): Int = limits.getOrElse(path.segmentAt(along)) { 0 }
}
