package app.maxygame.scratchcode.engine

import java.util.IdentityHashMap

/** Taille des images de costumes (en pixels de la scène), lue directement dans le fichier : PNG, JPEG ou SVG. */
object Images {
    private val cache = IdentityHashMap<Costume, DoubleArray>()

    /** Largeur et hauteur du costume sur la scène, à la taille 100 %. */
    fun size(c: Costume): DoubleArray = synchronized(cache) {
        cache.getOrPut(c) {
            val px = when (c.format) {
                "svg" -> svgSize(c.data)
                "png" -> pngSize(c.data)
                else -> jpegSize(c.data) ?: pngSize(c.data)
            } ?: intArrayOf(2, 2)
            val r = if (c.format == "svg") 1.0 else c.resolution.coerceAtLeast(1).toDouble()
            doubleArrayOf(px[0] / r, px[1] / r)
        }
    }

    private fun u16(d: ByteArray, i: Int) = ((d[i].toInt() and 255) shl 8) or (d[i + 1].toInt() and 255)
    private fun u32(d: ByteArray, i: Int) = (u16(d, i) shl 16) or u16(d, i + 2)

    fun pngSize(d: ByteArray): IntArray? =
        if (d.size > 24 && d[1] == 'P'.code.toByte() && d[2] == 'N'.code.toByte()) intArrayOf(u32(d, 16), u32(d, 20)) else null

    fun jpegSize(d: ByteArray): IntArray? {
        if (d.size < 4 || (d[0].toInt() and 255) != 0xFF || (d[1].toInt() and 255) != 0xD8) return null
        var i = 2
        while (i + 9 < d.size) {
            if ((d[i].toInt() and 255) != 0xFF) { i++; continue }
            val m = d[i + 1].toInt() and 255
            if (m in 0xC0..0xCF && m != 0xC4 && m != 0xC8 && m != 0xCC) return intArrayOf(u16(d, i + 7), u16(d, i + 5))
            i += 2 + u16(d, i + 2)
        }
        return null
    }

    private val svgTag = Regex("<svg[^>]*>", RegexOption.IGNORE_CASE)
    private fun attr(tag: String, name: String): Double? =
        Regex("""\s$name\s*=\s*["']\s*([-\d.eE]+)""").find(tag)?.groupValues?.get(1)?.toDoubleOrNull()

    fun svgSize(d: ByteArray): IntArray? {
        val tag = svgTag.find(String(d, Charsets.UTF_8).take(4000))?.value ?: return null
        var w = attr(tag, "width")
        var h = attr(tag, "height")
        if (w == null || h == null) {
            val vb = Regex("""viewBox\s*=\s*["']([^"']+)""").find(tag)?.groupValues?.get(1)
                ?.trim()?.split(Regex("[\\s,]+"))?.mapNotNull { it.toDoubleOrNull() }
            if (vb != null && vb.size == 4) { w = vb[2]; h = vb[3] }
        }
        if (w == null || h == null) return null
        return intArrayOf(kotlin.math.ceil(w).toInt().coerceAtLeast(1), kotlin.math.ceil(h).toInt().coerceAtLeast(1))
    }
}
