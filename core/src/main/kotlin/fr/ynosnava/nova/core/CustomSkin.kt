package fr.ynosnava.nova.core

import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/** Le thème de l'utilisateur : le fond en clair, le fond en sombre, et l'accent. */
data class CustomColors(val light: Int = 0xFFF4F1EA.toInt(), val dark: Int = 0xFF17191E.toInt(), val accent: Int = 0xFF22D3EE.toInt())

/** Trois couleurs, tout le reste s'en déduit, toujours lisible. Même calcul que js/themes.js. */
object CustomSkin {
    private const val W = 0xFFFFFFFF.toInt()
    private const val B = 0xFF000000.toInt()
    private val made = LinkedHashMap<Triple<Int, Int, Boolean>, Skin>()

    /** Le même objet pour les mêmes couleurs : la carte ne se recharge que si elles changent. */
    @Synchronized fun of(c: CustomColors, night: Boolean): Skin {
        val bg = if (night) c.dark else c.light
        val key = Triple(bg, c.accent, night)
        made[key]?.let { return it }
        if (made.size > 12) made.clear()
        return build(bg, c.accent, night).also { made[key] = it }
    }

    private fun mix(a: Int, b: Int, t: Double): Int {
        var out = 0xFF
        for (s in listOf(16, 8, 0)) { val x = a shr s and 255; val y = b shr s and 255; out = out shl 8 or floor(x + (y - x) * t + .5).toInt() }
        return out
    }
    private fun lum(c: Int): Double {
        fun f(s: Int): Double { val v = (c shr s and 255) / 255.0; return if (v <= 0.03928) v / 12.92 else ((v + 0.055) / 1.055).pow(2.4) }
        return 0.2126 * f(16) + 0.7152 * f(8) + 0.0722 * f(0)
    }
    fun contrast(a: Int, b: Int): Double { val x = lum(a); val y = lum(b); return (max(x, y) + 0.05) / (min(x, y) + 0.05) }

    /** Pousse [c] vers [ink], juste assez pour se lire sur tous les fonds donnés. */
    private fun readable(c: Int, ink: Int, grounds: List<Int>, least: Double = 4.5): Int {
        for (k in 0..20) { val v = mix(c, ink, k / 20.0); if (grounds.all { contrast(v, it) >= least }) return v }
        return ink
    }

    private fun build(bg: Int, accent: Int, night: Boolean): Skin {
        val light = contrast(B, bg) > contrast(W, bg)
        val base = Skin.of(Look.FAIRPHONE, !light)
        val far = if (light) B else W; val near = if (light) W else B
        // Sur un fond moyen, le relief part du côté qui garde le texte lisible.
        fun relief(c: Int, t: Double) = if (contrast(far, c) >= 6) c else mix(bg, near, t)
        val panel = if (light) mix(bg, W, .55) else relief(mix(bg, W, .05), .14)
        val raised = relief(if (light) mix(bg, B, .05) else mix(bg, W, .11), .28)
        val all = listOf(bg, panel, raised)
        val ink = readable(mix(bg, far, .88), far, all, 7.0)
        fun text(c: Int, vararg more: Int) = readable(c, ink, all + more.toList())
        val over = mix(panel, base.offline, .16).let { if (contrast(far, it) >= 5) it else panel }
        val muted = text(mix(ink, bg, .4)); val water = mix(bg, 0xFF3F9FCF.toInt(), if (light) .38 else .28)
        fun css(c: Int) = "#%06x".format(c and 0xFFFFFF)
        fun ground(t: Double) = css(mix(bg, ink, t))
        val dark = 0xFF14181A.toInt()
        return Skin(
            light, night, void = bg, panel = panel, raised = raised, signal = text(accent), fill = accent,
            onFill = if (contrast(accent, dark) >= 4.5) dark else if (contrast(accent, W) > contrast(accent, B)) W else B,
            online = text(base.online), offline = text(base.offline, over), warn = text(base.warn), ink = ink, muted = muted, dim = mix(bg, ink, .35),
            motorway = text(base.motorway), road = text(base.road), route = accent,
            routeCasing = if (!light && contrast(accent, bg) < 2) ink else mix(accent, B, .65), alt = base.alt, altCasing = base.altCasing,
            lowBack = base.lowBack, midBack = base.midBack, highBack = base.highBack, over = over, police = text(base.police), shieldA = text(base.shieldA), shieldN = text(base.shieldN), shieldD = text(base.shieldD),
            // Les prix gardent leur vert, leur jaune et leur rouge sur n'importe quel fond.
            lowInk = base.lowInk, midInk = base.midInk, highInk = base.highInk,
            map = Skin.Map(
                land = css(bg), park = css(mix(bg, 0xFF5FAE54.toInt(), if (light) .28 else .18)), built = ground(.03), water = css(water), building = ground(.08),
                casing = if (light) ground(.22) else css(mix(bg, B, .45)), minor = if (light) css(mix(bg, W, .85)) else ground(.12), secondary = if (light) css(W) else ground(.2),
                primary = if (light) ground(.12) else ground(.3), motorwayRoad = if (light) ground(.2) else ground(.42), path = ground(.2), rail = ground(.18),
                text = css(ink), label = css(readable(muted, ink, listOf(bg))), halo = if (light) css(mix(bg, W, .6)) else css(mix(bg, B, .35)),
                waterText = css(readable(0xFF2F7AA0.toInt(), ink, listOf(water), 3.0)), border = ground(.35),
            ),
        )
    }
}
