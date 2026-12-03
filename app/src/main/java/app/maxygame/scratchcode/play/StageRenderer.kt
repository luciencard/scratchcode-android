package app.maxygame.scratchcode.play

import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import app.maxygame.scratchcode.engine.Actor
import app.maxygame.scratchcode.engine.Runtime
import app.maxygame.scratchcode.engine.V
import kotlin.math.cos
import kotlin.math.sin

/** Dessine la scène (arrière-plan, stylo, lutins, bulles, variables) sur un Canvas Android. */
object StageRenderer {
    private val bmpPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD) }
    private val dst = RectF()
    private val src = Rect()

    /** `k` = pixels d'écran par pixel de scène (la scène fait 480 × 360). */
    fun draw(c: Canvas, rt: Runtime, host: AndroidHost, k: Float) {
        c.save()
        c.clipRect(0f, 0f, 480 * k, 360 * k)
        c.drawColor(android.graphics.Color.WHITE)
        drawActor(c, rt.stage, k)
        src.set(0, 0, host.pen.width, host.pen.height)
        dst.set(0f, 0f, 480 * k, 360 * k)
        c.drawBitmap(host.pen, src, dst, bmpPaint)
        for (a in rt.layers.toList()) if (a.visible) drawActor(c, a, k)
        for (a in rt.layers.toList()) if (a.visible && a.say != null) bubble(c, a, k)
        monitors(c, rt, k)
        c.restore()
    }

    fun drawActor(c: Canvas, a: Actor, k: Float) {
        val cos = a.currentCostume ?: return
        val svg = cos.format == "svg"
        val scale = if (a.isStage) k else (k * a.size / 100).toFloat()
        val bmp = CostumeBitmaps.get(cos, scale) ?: return
        val ppu = if (svg) {
            // pixels de l'image par unité du costume
            bmp.width / app.maxygame.scratchcode.engine.Images.size(cos)[0].toFloat()
        } else cos.resolution.coerceAtLeast(1).toFloat()
        val cx = if (svg) cos.centerX.toFloat() * ppu else cos.centerX.toFloat()
        val cy = if (svg) cos.centerY.toFloat() * ppu else cos.centerY.toFloat()
        c.save()
        if (a.isStage) {
            c.translate(240 * k, 180 * k)
        } else {
            c.translate(((a.x + 240) * k).toFloat(), ((180 - a.y) * k).toFloat())
            when (a.rotationStyle) {
                "all around" -> c.rotate((a.direction - 90).toFloat())
                "left-right" -> if (a.direction < 0) c.scale(-1f, 1f)
            }
        }
        val s = scale / ppu
        c.scale(s, s)
        bmpPaint.alpha = (255 * (1 - (a.effects["GHOST"] ?: 0.0) / 100)).toInt().coerceIn(0, 255)
        bmpPaint.colorFilter = filter(a)
        c.drawBitmap(bmp, -cx, -cy, bmpPaint)
        bmpPaint.alpha = 255
        bmpPaint.colorFilter = null
        c.restore()
    }

    private fun filter(a: Actor): ColorMatrixColorFilter? {
        val color = a.effects["COLOR"] ?: 0.0
        val bright = a.effects["BRIGHTNESS"] ?: 0.0
        if (color == 0.0 && bright == 0.0) return null
        val m = ColorMatrix()
        if (color != 0.0) m.postConcat(hueRotate(Math.toRadians((color / 200 * 360) % 360)))
        if (bright != 0.0) {
            val b = (bright * 2.55).toFloat()
            m.postConcat(ColorMatrix(floatArrayOf(1f, 0f, 0f, 0f, b, 0f, 1f, 0f, 0f, b, 0f, 0f, 1f, 0f, b, 0f, 0f, 0f, 1f, 0f)))
        }
        return ColorMatrixColorFilter(m)
    }

    private fun hueRotate(r: Double): ColorMatrix {
        val c = cos(r).toFloat(); val s = sin(r).toFloat()
        val lr = 0.213f; val lg = 0.715f; val lb = 0.072f
        return ColorMatrix(floatArrayOf(
            lr + c * (1 - lr) + s * (-lr), lg + c * (-lg) + s * (-lg), lb + c * (-lb) + s * (1 - lb), 0f, 0f,
            lr + c * (-lr) + s * 0.143f, lg + c * (1 - lg) + s * 0.140f, lb + c * (-lb) + s * (-0.283f), 0f, 0f,
            lr + c * (-lr) + s * (-(1 - lr)), lg + c * (-lg) + s * lg, lb + c * (1 - lb) + s * lb, 0f, 0f,
            0f, 0f, 0f, 1f, 0f,
        ))
    }

    private fun bubble(c: Canvas, a: Actor, k: Float) {
        val msg = a.say ?: return
        val b = a.bounds()
        text.textSize = 13 * k
        text.color = 0xFF575E75.toInt()
        val maxW = 170 * k
        val lines = wrap(msg, maxW)
        val lh = 16 * k
        val w = (lines.maxOf { text.measureText(it) } + 16 * k).coerceAtLeast(40 * k)
        val h = lines.size * lh + 12 * k
        var left = ((b.right + 240) * k).toFloat()
        if (left + w > 480 * k) left = ((b.left + 240) * k).toFloat() - w
        left = left.coerceIn(0f, 480 * k - w)
        val top = (((180 - b.top) * k).toFloat() - h - 10 * k).coerceIn(0f, 360 * k - h)
        dst.set(left, top, left + w, top + h)
        fill.color = 0xFFFFFFFF.toInt()
        stroke.color = 0x33000000
        stroke.strokeWidth = 1.5f * k
        val r = if (a.thinking) 14 * k else 10 * k
        c.drawRoundRect(dst, r, r, fill)
        c.drawRoundRect(dst, r, r, stroke)
        if (a.thinking) {
            c.drawCircle(left + 14 * k, top + h + 6 * k, 4 * k, fill); c.drawCircle(left + 14 * k, top + h + 6 * k, 4 * k, stroke)
        } else {
            val p = android.graphics.Path()
            p.moveTo(left + 12 * k, top + h - 1); p.lineTo(left + 10 * k, top + h + 9 * k); p.lineTo(left + 24 * k, top + h - 1); p.close()
            c.drawPath(p, fill)
        }
        lines.forEachIndexed { i, l -> c.drawText(l, left + 8 * k, top + 6 * k + (i + 1) * lh - 4 * k, text) }
    }

    private fun wrap(s: String, maxW: Float): List<String> {
        val out = ArrayList<String>()
        for (para in s.split("\n")) {
            var cur = ""
            for (w in para.split(" ")) {
                val t = if (cur.isEmpty()) w else "$cur $w"
                if (text.measureText(t) <= maxW || cur.isEmpty()) cur = t else { out += cur; cur = w }
            }
            out += cur
        }
        return out.take(8)
    }

    private fun monitors(c: Canvas, rt: Runtime, k: Float) {
        var y = 6 * k
        text.textSize = 11 * k
        for (m in rt.monitors.values.toList()) {
            val label = (m.owner?.let { "${it.name}: " } ?: "") + m.name
            val v = rt.monitorValue(m)
            if (m.isList) {
                val items = (v as List<*>).take(12)
                val w = 120 * k
                val h = (items.size * 16 + 24) * k
                dst.set(6 * k, y, 6 * k + w, y + h)
                fill.color = 0xFFE6F0FF.toInt(); c.drawRoundRect(dst, 6 * k, 6 * k, fill)
                text.color = 0xFF575E75.toInt(); c.drawText(label, 10 * k, y + 14 * k, text)
                items.forEachIndexed { i, it ->
                    dst.set(10 * k, y + (20 + i * 16) * k, 2 * k + w, y + (34 + i * 16) * k)
                    fill.color = 0xFFFC662C.toInt(); c.drawRoundRect(dst, 3 * k, 3 * k, fill)
                    text.color = 0xFFFFFFFF.toInt(); c.drawText("${i + 1}  ${V.str(it)}", 14 * k, y + (31 + i * 16) * k, text)
                }
                y += h + 6 * k
            } else {
                val value = V.str(v)
                text.color = 0xFF575E75.toInt()
                val lw = text.measureText(label)
                val vw = text.measureText(value).coerceAtLeast(20 * k)
                dst.set(6 * k, y, 6 * k + lw + vw + 22 * k, y + 22 * k)
                fill.color = 0xFFE6F0FF.toInt(); c.drawRoundRect(dst, 5 * k, 5 * k, fill)
                c.drawText(label, 11 * k, y + 15 * k, text)
                dst.set(lw + 15 * k, y + 3 * k, lw + vw + 25 * k, y + 19 * k)
                fill.color = 0xFFFF8C1A.toInt(); c.drawRoundRect(dst, 4 * k, 4 * k, fill)
                text.color = 0xFFFFFFFF.toInt(); c.drawText(value, lw + 20 * k, y + 15 * k, text)
                y += 28 * k
            }
        }
    }
}
