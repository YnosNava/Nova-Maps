package fr.ynosnava.nova.core

import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlin.math.hypot
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/** Un partage de position en cours. La clé ne part jamais au serveur : elle n'est que dans le lien. */
data class Share(
    val id: String,
    /** Le droit d'écrire et d'arrêter, connu du seul téléphone. */
    val token: String,
    val key: String,
    /** La fin, en millisecondes. */
    val end: Long,
    /** Secondes entre deux envois. */
    val every: Int,
    val image: Boolean = false,
) {
    fun link(site: String) = "$site/suivi/#$id.$key"
}

/**
 * Ce que le téléphone envoie : deux messages chiffrés (AES-256-GCM), que seul le lien permet de lire.
 * « fond » change rarement : itinéraire, image, rythme. « pos » part à chaque envoi.
 */
object Sharing {
    const val POS = "pos"
    const val BACK = "fond"
    private val random = SecureRandom()
    private val b64 = Base64.getUrlEncoder().withoutPadding()

    fun newKey(): String = b64.encodeToString(ByteArray(32).also(random::nextBytes))

    /** [kind] est scellé avec le message : le serveur ne peut pas prendre l'un pour l'autre. */
    fun seal(key: String, kind: String, text: String, iv: ByteArray = ByteArray(12).also(random::nextBytes)): String {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, SecretKeySpec(Base64.getUrlDecoder().decode(key), "AES"), GCMParameterSpec(128, iv))
        c.updateAAD(kind.toByteArray())
        return b64.encodeToString(iv + c.doFinal(text.toByteArray()))
    }

    fun open(key: String, kind: String, sealed: String): String {
        val raw = Base64.getUrlDecoder().decode(sealed)
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, SecretKeySpec(Base64.getUrlDecoder().decode(key), "AES"), GCMParameterSpec(128, raw, 0, 12))
        c.updateAAD(kind.toByteArray())
        return String(c.doFinal(raw, 12, raw.size - 12))
    }

    /** La réponse du serveur ; [over] : ce partage n'existe plus. */
    class Reply(val id: String?, val token: String?, val end: Long?, val over: Boolean, val ok: Boolean)

    fun reply(text: String): Reply = parse(text).let { r -> Reply(r.str("id"), r.str("jeton"), r.num("fin")?.let { (it * 1000).toLong() }, r.bool("fini"), r.bool("ok") || r.str("id") != null || r.bool("fini")) }

    /** [now] sert à dire l'âge du point : les horloges du téléphone et du serveur ne sont pas les mêmes. */
    fun position(fix: Fix, guidance: Guidance?, now: Long): String = buildJsonObject {
        val snapped = guidance != null && !guidance.offRoute
        put("a", round6(if (snapped) guidance.position.lat else fix.at.lat)); put("o", round6(if (snapped) guidance.position.lon else fix.at.lon))
        put("v", (fix.speed * 10).roundToInt() / 10.0)
        (if (snapped) guidance.bearing else fix.bearing)?.let { put("c", it.roundToInt() % 360) }
        put("p", fix.accuracy.roundToInt())
        put("d", (now - fix.timeMs).coerceIn(0, 86_400_000))
        if (guidance != null) { put("s", guidance.remainingTime.roundToInt()); put("m", guidance.remainingDistance.roundToInt()); if (snapped) put("l", guidance.along.roundToInt()); if (guidance.arrived) put("f", true) }
    }.toString()

    /** [image] : un PNG en base64, ou null. */
    fun back(share: Share, route: Route?, destination: Place?, stops: List<Place>, image: String?, turns: Boolean, color: String): String = buildJsonObject {
        put("n", share.every); put("k", color)
        if (image != null) { put("i", image); put("t", turns) }
        if (route != null) {
            put("r", encodePolyline(simplify(route.path.points)))
            put("L", route.length.roundToInt()); put("M", route.mode.name)
            // Où l'on devrait en être, et quand : le suivi avance à ce rythme entre deux envois.
            putJsonArray("e") {
                var t = 0.0
                for (s in route.steps) { addJsonArray { add(s.along.roundToInt()); add(t.roundToInt()) }; t += s.duration }
                addJsonArray { add(route.length.roundToInt()); add(t.roundToInt()) }
            }
            if (destination != null) put("z", destination.name)
            putJsonArray("q") { stops.forEach { p -> addJsonArray { add(round6(p.at.lat)); add(round6(p.at.lon)); add(p.name) } } }
        }
    }.toString()

    private fun round6(v: Double) = (v * 1e6).roundToLong() / 1e6
}

/** Allège un tracé : les points à moins de [tolerance] mètres de la ligne disparaissent. */
fun simplify(points: List<LatLon>, tolerance: Double = 4.0): List<LatLon> {
    if (points.size < 3) return points
    val keep = BooleanArray(points.size); keep[0] = true; keep[points.lastIndex] = true
    val todo = ArrayDeque<Pair<Int, Int>>(); todo += 0 to points.lastIndex
    while (todo.isNotEmpty()) {
        val (a, b) = todo.removeLast()
        val p = points[a]; val q = points[b]
        val kx = 111_195 * cos(Math.toRadians(p.lat)); val ky = 111_195.0
        val dx = (q.lon - p.lon) * kx; val dy = (q.lat - p.lat) * ky; val l2 = dx * dx + dy * dy
        var far = 0.0; var at = -1
        for (i in a + 1 until b) {
            val x = (points[i].lon - p.lon) * kx; val y = (points[i].lat - p.lat) * ky
            val t = if (l2 == 0.0) 0.0 else ((x * dx + y * dy) / l2).coerceIn(0.0, 1.0)
            val d = hypot(x - t * dx, y - t * dy)
            if (d > far) { far = d; at = i }
        }
        if (far > tolerance) { keep[at] = true; todo += a to at; todo += at to b }
    }
    return points.filterIndexed { i, _ -> keep[i] }
}

fun encodePolyline(points: List<LatLon>, precision: Int = 5): String {
    val f = generateSequence(1.0) { it * 10 }.elementAt(precision)
    val out = StringBuilder()
    fun put(v: Long) {
        var n = if (v < 0) (v shl 1).inv() else v shl 1
        while (n >= 0x20) { out.append(((n and 0x1f or 0x20) + 63).toInt().toChar()); n = n shr 5 }
        out.append((n + 63).toInt().toChar())
    }
    var lat = 0L; var lon = 0L
    for (p in points) { val a = (p.lat * f).roundToLong(); val o = (p.lon * f).roundToLong(); put(a - lat); put(o - lon); lat = a; lon = o }
    return out.toString()
}
