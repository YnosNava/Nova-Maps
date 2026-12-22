package fr.ynosnava.nova.core

import kotlinx.serialization.json.JsonArray

/** Les versions publiées sur GitHub. On compare des étiquettes comme v0.2.0-alpha. */
object Updates {
    const val URL = "https://api.github.com/repos/YnosNava/Nova-Maps/releases?per_page=10"

    private fun numbers(v: String) = v.removePrefix("v").substringBefore('-').split('.').map { it.toIntOrNull() ?: 0 }

    fun compare(a: String, b: String): Int {
        val x = numbers(a); val y = numbers(b)
        for (i in 0 until maxOf(x.size, y.size)) { val c = x.getOrElse(i) { 0 }.compareTo(y.getOrElse(i) { 0 }); if (c != 0) return c }
        // À numéro égal, la version finale passe devant l'alpha.
        return ("-" !in a).compareTo("-" !in b)
    }

    fun newer(body: String, current: String): Pair<String, String>? = (json.parseToJsonElement(body) as? JsonArray).orEmpty().mapNotNull { r ->
        val apk = r.arr("assets").firstOrNull { it.str("name")?.endsWith(".apk") == true }?.str("browser_download_url")
        val tag = r.str("tag_name")
        if (tag == null || apk == null || r.bool("draft")) null else tag to apk
    }.maxWithOrNull { a, b -> compare(a.first, b.first) }?.takeIf { compare(it.first, current) > 0 }
}
