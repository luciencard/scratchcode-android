package app.maxygame.scratchcode.play

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.media.AudioAttributes
import android.media.MediaDataSource
import android.media.MediaPlayer
import android.media.PlaybackParams
import app.maxygame.scratchcode.engine.Actor
import app.maxygame.scratchcode.engine.Costume
import app.maxygame.scratchcode.engine.Host
import app.maxygame.scratchcode.engine.Images
import app.maxygame.scratchcode.engine.Playing
import app.maxygame.scratchcode.engine.Sound
import com.caverock.androidsvg.SVG
import java.util.IdentityHashMap
import kotlin.math.ceil
import kotlin.math.pow

/** Images des costumes, prêtes à dessiner (les SVG sont rendus à la bonne taille avec AndroidSVG). */
object CostumeBitmaps {
    private class Entry(val scale: Float, val bmp: Bitmap)
    private val cache = IdentityHashMap<Costume, Entry>()

    /** `scale` = pixels d'écran par pixel de scène × taille du lutin. */
    fun get(c: Costume, scale: Float): Bitmap? = synchronized(cache) {
        val wanted = if (c.format == "svg") bucket(scale) else 1f
        cache[c]?.let { if (it.scale == wanted) return it.bmp }
        val bmp = try {
            if (c.format == "svg") renderSvg(c, wanted) else BitmapFactory.decodeByteArray(c.data, 0, c.data.size)
        } catch (_: Throwable) { null } ?: return null
        cache[c] = Entry(wanted, bmp)
        bmp
    }

    /** Les SVG sont refaits seulement quand l'échelle change vraiment (paliers ×1, ×1.5, ×2…). */
    private fun bucket(s: Float): Float {
        val steps = floatArrayOf(0.5f, 1f, 1.5f, 2f, 3f, 4f, 6f)
        return steps.firstOrNull { it >= s } ?: 6f
    }

    private fun renderSvg(c: Costume, scale: Float): Bitmap? {
        val svg = SVG.getFromString(String(c.data, Charsets.UTF_8))
        val wh = Images.size(c)
        val w = ceil(wh[0] * scale).toInt().coerceIn(1, 4096)
        val h = ceil(wh[1] * scale).toInt().coerceIn(1, 4096)
        svg.documentWidth = wh[0].toFloat()
        svg.documentHeight = wh[1].toFloat()
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.scale(scale, scale)
        svg.renderToCanvas(canvas)
        return bmp
    }

    fun clear() = synchronized(cache) { cache.clear() }
}

private class BytesSource(private val d: ByteArray) : MediaDataSource() {
    override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
        if (position >= d.size) return -1
        val n = minOf(size.toLong(), d.size - position).toInt()
        System.arraycopy(d, position.toInt(), buffer, offset, n)
        return n
    }
    override fun getSize() = d.size.toLong()
    override fun close() {}
}

private class PlayerHandle(val mp: MediaPlayer) : Playing {
    @Volatile override var done = false
    override fun stop() {
        if (!done) { done = true; try { mp.stop() } catch (_: Throwable) {}; mp.release() }
    }
}

/** L'appareil vu par le moteur : sons (MediaPlayer), calque du stylo (Bitmap 960×720). */
class AndroidHost(private val onError: (String) -> Unit) : Host {
    val pen: Bitmap = Bitmap.createBitmap(960, 720, Bitmap.Config.ARGB_8888)
    private val penCanvas = Canvas(pen)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND; style = Paint.Style.STROKE }
    private val players = ArrayList<PlayerHandle>()
    var penVersion = 0
        private set

    private fun px(x: Double) = ((x + 240) * 2).toFloat()
    private fun py(y: Double) = ((180 - y) * 2).toFloat()

    override fun penLine(x1: Double, y1: Double, x2: Double, y2: Double, argb: Int, size: Double) {
        paint.color = argb
        paint.strokeWidth = (size * 2).toFloat()
        if (x1 == x2 && y1 == y2) {
            paint.style = Paint.Style.FILL
            penCanvas.drawCircle(px(x1), py(y1), (size).toFloat().coerceAtLeast(0.5f), paint)
            paint.style = Paint.Style.STROKE
        } else penCanvas.drawLine(px(x1), py(y1), px(x2), py(y2), paint)
        penVersion++
    }

    override fun penClear() {
        pen.eraseColor(0)
        penVersion++
    }

    override fun penStamp(actor: Actor) {
        StageRenderer.drawActor(penCanvas, actor, 2f)
        penVersion++
    }

    override fun playSound(actor: Actor, sound: Sound): Playing? {
        return try {
            val mp = MediaPlayer()
            mp.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_GAME).build())
            mp.setDataSource(BytesSource(sound.data))
            mp.prepare()
            val vol = (actor.volume / 100).toFloat().coerceIn(0f, 1f)
            val pan = ((actor.soundEffects["PAN"] ?: 0.0) / 100).toFloat()
            mp.setVolume(vol * (1 - pan.coerceAtLeast(0f)), vol * (1 + pan.coerceAtMost(0f)))
            val pitch = actor.soundEffects["PITCH"] ?: 0.0
            if (pitch != 0.0) {
                val f = 2.0.pow(pitch / 120).toFloat()
                mp.playbackParams = PlaybackParams().setPitch(f).setSpeed(f)
            }
            val h = PlayerHandle(mp)
            mp.setOnCompletionListener { h.done = true; it.release() }
            mp.start()
            synchronized(players) { players.removeAll { it.done }; players += h }
            h
        } catch (e: Throwable) {
            null
        }
    }

    override fun stopSounds() {
        synchronized(players) { players.forEach { it.stop() }; players.clear() }
    }

    override fun runtimeError(sprite: String, line: Int, message: String) = onError("$sprite : $message")

    fun release() {
        stopSounds()
    }
}
