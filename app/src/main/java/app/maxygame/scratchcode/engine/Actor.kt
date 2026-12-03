package app.maxygame.scratchcode.engine

import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** Rectangle en coordonnées de la scène (x vers la droite, y vers le haut). */
data class Box(val left: Double, val right: Double, val bottom: Double, val top: Double) {
    fun intersects(o: Box) = left < o.right && right > o.left && bottom < o.top && top > o.bottom
    fun contains(x: Double, y: Double) = x in left..right && y in bottom..top
}

/** État du stylo, comme dans Scratch : couleur (0-100), saturation, luminosité, transparence et taille. */
class PenState {
    var down = false
    var color = 66.66
    var saturation = 100.0
    var brightness = 100.0
    var transparency = 0.0
    var size = 1.0

    fun copyFrom(o: PenState) {
        down = o.down; color = o.color; saturation = o.saturation
        brightness = o.brightness; transparency = o.transparency; size = o.size
    }

    fun argb(): Int {
        val h = ((color % 100 + 100) % 100) / 100.0 * 6.0
        val s = (saturation / 100).coerceIn(0.0, 1.0)
        val v = (brightness / 100).coerceIn(0.0, 1.0)
        val i = h.toInt() % 6
        val f = h - kotlin.math.floor(h)
        val p = v * (1 - s); val q = v * (1 - f * s); val t = v * (1 - (1 - f) * s)
        val (r, g, b) = when (i) {
            0 -> Triple(v, t, p); 1 -> Triple(q, v, p); 2 -> Triple(p, v, t)
            3 -> Triple(p, q, v); 4 -> Triple(t, p, v); else -> Triple(v, p, q)
        }
        val a = (1 - transparency / 100).coerceIn(0.0, 1.0)
        return ((a * 255).toInt() shl 24) or ((r * 255).toInt() shl 16) or ((g * 255).toInt() shl 8) or (b * 255).toInt()
    }

    fun setRgb(rgb: Int) {
        val r = ((rgb shr 16) and 255) / 255.0
        val g = ((rgb shr 8) and 255) / 255.0
        val b = (rgb and 255) / 255.0
        val mx = max(r, max(g, b)); val mn = min(r, min(g, b)); val d = mx - mn
        var h = when {
            d == 0.0 -> 0.0
            mx == r -> ((g - b) / d) % 6
            mx == g -> (b - r) / d + 2
            else -> (r - g) / d + 4
        } / 6.0
        if (h < 0) h += 1
        color = h * 100
        saturation = if (mx == 0.0) 0.0 else d / mx * 100
        brightness = mx * 100
        val a = (rgb ushr 24) and 255
        transparency = if (a == 0) 0.0 else (1 - a / 255.0) * 100
    }
}

/** Un lutin pendant l'exécution (l'original ou un clone), ou la scène. */
class Actor(val sprite: SpriteModel, val isClone: Boolean) {
    val isStage get() = sprite.isStage
    val name get() = sprite.name
    var x = sprite.x
    var y = sprite.y
    var direction = sprite.direction
    var size = sprite.size
    var visible = sprite.visible
    var costume = sprite.costume.coerceIn(0, (sprite.costumes.size - 1).coerceAtLeast(0))
    var rotationStyle = sprite.rotationStyle
    var draggable = sprite.draggable
    var volume = sprite.volume
    val effects = HashMap<String, Double>()
    val soundEffects = HashMap<String, Double>()
    var say: String? = null
    var thinking = false
    var sayId = 0
    val vars = LinkedHashMap<String, Any>()
    val lists = LinkedHashMap<String, MutableList<Any>>()
    val pen = PenState()
    var removed = false

    init {
        if (!isClone) {
            vars.putAll(sprite.variables)
            for ((k, v) in sprite.lists) lists[k] = ArrayList(v)
        }
    }

    fun cloneOf(): Actor {
        val c = Actor(sprite, true)
        c.x = x; c.y = y; c.direction = direction; c.size = size; c.visible = visible
        c.costume = costume; c.rotationStyle = rotationStyle; c.draggable = draggable; c.volume = volume
        c.effects.putAll(effects); c.soundEffects.putAll(soundEffects)
        c.vars.putAll(vars)
        for ((k, v) in lists) c.lists[k] = ArrayList(v)
        c.pen.copyFrom(pen)
        return c
    }

    val currentCostume: Costume? get() = sprite.costumes.getOrNull(costume)

    /** Rectangle occupé sur la scène (en tenant compte de la taille, de la rotation et du centre du costume). */
    fun bounds(): Box {
        val c = currentCostume ?: return Box(x, x, y, y)
        val wh = Images.size(c)
        val s = size / 100.0
        val res = if (c.format == "svg") 1.0 else c.resolution.coerceAtLeast(1).toDouble()
        val cx = c.centerX / res * s
        val cy = c.centerY / res * s
        var l = -cx; var r = wh[0] * s - cx
        val t = cy; val b = cy - wh[1] * s
        if (rotationStyle == "left-right" && direction < 0) { val nl = -r; r = -l; l = nl }
        if (rotationStyle != "all around" || direction == 90.0) return Box(x + l, x + r, y + b, y + t)
        val a = Math.toRadians(direction - 90)
        val ca = cos(a); val sa = sin(a)
        var minX = Double.MAX_VALUE; var maxX = -Double.MAX_VALUE
        var minY = Double.MAX_VALUE; var maxY = -Double.MAX_VALUE
        for (px in doubleArrayOf(l, r)) for (py in doubleArrayOf(b, t)) {
            // rotation dans le sens des aiguilles d'une montre (y vers le haut)
            val rx = px * ca + py * sa
            val ry = -px * sa + py * ca
            minX = min(minX, rx); maxX = max(maxX, rx); minY = min(minY, ry); maxY = max(maxY, ry)
        }
        return Box(x + minX, x + maxX, y + minY, y + maxY)
    }
}
