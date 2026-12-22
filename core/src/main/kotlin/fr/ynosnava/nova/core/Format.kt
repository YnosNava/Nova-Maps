package fr.ynosnava.nova.core

import java.util.Locale
import kotlin.math.roundToInt

fun formatDistance(m: Double): String = when {
    m < 15 -> "0 m"
    m < 250 -> "${(m / 10).roundToInt() * 10} m"
    m < 975 -> "${(m / 50).roundToInt() * 50} m"
    m < 9950 -> String.format(Locale.FRANCE, "%.1f km", m / 1000)
    else -> "${(m / 1000).roundToInt()} km"
}

fun formatDuration(seconds: Double): String {
    val min = maxOf(1, (seconds / 60).roundToInt())
    return when {
        min < 60 -> "$min min"
        min % 60 == 0 -> "${min / 60} h"
        else -> "${min / 60} h ${(min % 60).toString().padStart(2, '0')}"
    }
}

/** La distance telle qu'on la dit : « deux kilomètres », jamais « 2,0 km ». */
fun speakDistance(m: Double): String = when {
    m < 975 -> "${if (m < 100) (m / 10).roundToInt() * 10 else (m / 50).roundToInt() * 50} mètres"
    m < 1250 -> "un kilomètre"
    else -> {
        val v = (m / 500).roundToInt() / 2.0
        if (v % 1.0 == 0.0) "${v.toInt()} kilomètres" else "${v.toInt()} ${if (v < 2) "kilomètre" else "kilomètres"} et demi"
    }
}
