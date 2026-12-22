package fr.ynosnava.nova.core

import kotlinx.serialization.json.JsonArray

/** Une version publiée. [sha256] est l'empreinte de l'APK calculée par GitHub. */
data class Release(val tag: String, val url: String, val size: Long, val sha256: String?, val notes: String)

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

    fun newer(body: String, current: String): Release? = (json.parseToJsonElement(body) as? JsonArray).orEmpty().mapNotNull { r ->
        val apk = r.arr("assets").firstOrNull { it.str("name")?.endsWith(".apk") == true }
        val tag = r.str("tag_name"); val url = apk.str("browser_download_url")
        if (tag == null || url == null || r.bool("draft")) null
        else Release(tag, url, apk.num("size")?.toLong() ?: 0, apk.str("digest")?.takeIf { it.startsWith("sha256:") }?.removePrefix("sha256:"), notes(r.str("body").orEmpty()))
    }.maxWithOrNull { a, b -> compare(a.tag, b.tag) }?.takeIf { compare(it.tag, current) > 0 }

    /** Le texte de la version sans ses signes Markdown, et sans la partie installation, inutile ici. */
    fun notes(body: String): String {
        val lines = ArrayList<String>(); var skip = false
        for (l in body.lines()) {
            if (l.startsWith("## ")) skip = l.contains("installation", true)
            if (!skip) lines += l.replace(Regex("^#+ "), "").replace("**", "").replace("`", "").replace(Regex("^[-*] "), "• ").trim()
        }
        return lines.joinToString("\n").replace(Regex("\n{3,}"), "\n\n").trim()
    }
}
