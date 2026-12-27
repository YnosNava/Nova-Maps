package fr.ynosnava.nova.map

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import fr.ynosnava.nova.data.Prefs
import java.io.File

/** Ce qui vous représente sur la carte : la flèche, sa couleur, ou l'image que vous avez choisie. */
data class Cursor(val color: Int? = null, val image: Long = 0, val turns: Boolean = true) {
    constructor(p: Prefs) : this(p.arrowColor, p.arrowImage, p.arrowTurns)

    /** [size] : le côté du carré où l'image doit tenir. Elle garde ses proportions et sa transparence. */
    fun arrow(context: Context, size: Int): Bitmap = (if (image > 0) runCatching { load(context, size) }.getOrNull() else null) ?: Icons.arrow(size, color ?: Icons.skin.route)
    fun dot(size: Int): Bitmap = Icons.dot(size, color ?: Icons.skin.route)

    companion object {
        private const val SIDE = 512
        private const val ARROW = "fleche.png"
        private fun file(c: Context) = file(c, ARROW)

        /** L'image d'un partage de position, à part de la flèche. */
        const val SHARE = "partage.png"
        private fun file(c: Context, name: String) = File(c.filesDir, name)
        fun has(c: Context, name: String) = file(c, name).exists()
        fun picture(c: Context, name: String, size: Int): Bitmap? = BitmapFactory.decodeFile(file(c, name).path)?.let { fit(it, minOf(size, maxOf(it.width, it.height))) }

        private fun load(c: Context, size: Int): Bitmap? = BitmapFactory.decodeFile(file(c).path)?.let { fit(it, size) }

        private fun fit(b: Bitmap, size: Int): Bitmap {
            val k = size.toFloat() / maxOf(b.width, b.height)
            // Par moitiés : une grande réduction d'un seul coup donnerait des bords hachés.
            var now = b
            while (maxOf(now.width, now.height) > size * 2) now = Bitmap.createScaledBitmap(now, maxOf(1, now.width / 2), maxOf(1, now.height / 2), true)
            return Bitmap.createScaledBitmap(now, maxOf(1, Math.round(b.width * k)), maxOf(1, Math.round(b.height * k)), true)
        }

        /** Les marges transparentes ne comptent pas : sans elles, l'image occupe toute la place prévue. */
        private fun trim(b: Bitmap): Bitmap {
            val px = IntArray(b.width * b.height); b.getPixels(px, 0, b.width, 0, 0, b.width, b.height)
            var l = b.width; var t = b.height; var r = -1; var d = -1
            for (y in 0 until b.height) for (x in 0 until b.width) if (px[y * b.width + x] ushr 24 > 12) { if (x < l) l = x; if (x > r) r = x; if (y < t) t = y; if (y > d) d = y }
            if (r < 0) throw IllegalArgumentException("Cette image est entièrement transparente.")
            return if (l == 0 && t == 0 && r == b.width - 1 && d == b.height - 1) b else Bitmap.createBitmap(b, l, t, r - l + 1, d - t + 1)
        }

        /** Copie l'image dans l'appli, réduite. Hors du fil d'affichage. Rend sa version. */
        fun import(c: Context, uri: Uri, name: String = ARROW): Long {
            val big = ImageDecoder.decodeBitmap(ImageDecoder.createSource(c.contentResolver, uri)) { d, info, _ ->
                val k = minOf(1f, SIDE * 2f / maxOf(info.size.width, info.size.height))
                d.setTargetSize(maxOf(1, (info.size.width * k).toInt()), maxOf(1, (info.size.height * k).toInt()))
                d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            }
            val cut = trim(big.copy(Bitmap.Config.ARGB_8888, false))
            val small = if (maxOf(cut.width, cut.height) > SIDE) fit(cut, SIDE) else cut
            val f = file(c, name); val t = File(f.path + ".tmp")
            t.outputStream().use { small.compress(Bitmap.CompressFormat.PNG, 100, it) }
            check(t.renameTo(f)) { "Écriture impossible." }
            return System.currentTimeMillis()
        }

        fun forget(c: Context) { file(c).delete() }
    }
}
