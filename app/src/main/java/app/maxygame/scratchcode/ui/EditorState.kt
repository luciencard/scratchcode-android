package app.maxygame.scratchcode.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import app.maxygame.scratchcode.ProjectStore
import app.maxygame.scratchcode.engine.Actor
import app.maxygame.scratchcode.engine.Costume
import app.maxygame.scratchcode.engine.ProjectModel
import app.maxygame.scratchcode.engine.Runtime
import app.maxygame.scratchcode.engine.Sound
import app.maxygame.scratchcode.engine.SpriteModel
import app.maxygame.scratchcode.io.Sb3
import app.maxygame.scratchcode.lang.CodeError
import app.maxygame.scratchcode.lang.Parser
import app.maxygame.scratchcode.play.AndroidHost
import app.maxygame.scratchcode.play.CostumeBitmaps
import java.io.ByteArrayOutputStream
import kotlin.math.max
import kotlin.math.min

/** Tout l'état d'un projet ouvert : lutin choisi, code en cours d'écriture, moteur, enregistrement. */
class EditorState(val project: ProjectModel, val store: ProjectStore) {
    val table = store.table
    var message by mutableStateOf<String?>(null)
    val host = AndroidHost { msg -> message = msg }
    var runtime by mutableStateOf<Runtime?>(null)
        private set
    var selected by mutableStateOf(if (project.sprites.isEmpty()) 0 else 1)
        private set
    var code by mutableStateOf(TextFieldValue(project.all.getOrNull(selected)?.code ?: ""))
        private set
    var errors by mutableStateOf<List<CodeError>>(emptyList())
        private set
    /** Augmente à chaque changement des lutins, costumes ou sons (pour redessiner les listes). */
    var version by mutableStateOf(0)
        private set
    var saved by mutableStateOf(true)
        private set

    init {
        rebuild()
        reparse()
    }

    val sprite: SpriteModel get() = project.all[selected.coerceIn(0, project.all.size - 1)]

    fun select(i: Int) {
        if (i !in project.all.indices) return
        selected = i
        code = TextFieldValue(sprite.code)
        reparse()
    }

    fun edit(v: TextFieldValue) {
        if (v.text != code.text) {
            sprite.code = v.text
            sprite.codeEdited = true
            saved = false
        }
        code = v
    }

    fun reparse() {
        errors = Parser(table).parse(sprite.code).errors
    }

    /** Insère une ligne de code à la position du curseur, avec l'indentation de la ligne courante. */
    fun insertLine(line: String, isC: Boolean) {
        val t = code.text
        val pos = code.selection.start.coerceIn(0, t.length)
        val lineStart = t.lastIndexOf('\n', pos - 1) + 1
        val lineEnd = t.indexOf('\n', pos).let { if (it < 0) t.length else it }
        val current = t.substring(lineStart, lineEnd)
        val indent = current.takeWhile { it == ' ' }
        val block = if (isC) "$line\n$indent    \n${indent}end" else line
        val insert: String
        val at: Int
        if (current.isBlank()) {
            insert = indent + block.replace("\n", "\n")
            at = lineStart
            val nt = t.substring(0, lineStart) + insert + t.substring(lineEnd)
            val cursor = if (isC) lineStart + indent.length + line.length + 1 + indent.length + 4 else lineStart + insert.length
            edit(TextFieldValue(nt, TextRange(cursor)))
        } else {
            insert = "\n" + indent + block
            at = lineEnd
            val nt = t.substring(0, at) + insert + t.substring(at)
            val cursor = if (isC) at + 1 + indent.length + line.length + 1 + indent.length + 4 else at + insert.length
            edit(TextFieldValue(nt, TextRange(cursor)))
        }
        reparse()
    }

    fun typeText(s: String, back: Int = 0) {
        val t = code.text
        val a = code.selection.min; val b = code.selection.max
        val nt = t.substring(0, a) + s + t.substring(b)
        edit(TextFieldValue(nt, TextRange(a + s.length - back)))
    }

    fun indent(out: Boolean) {
        val t = code.text
        val pos = code.selection.start.coerceIn(0, t.length)
        val ls = t.lastIndexOf('\n', pos - 1) + 1
        if (out) {
            val n = t.substring(ls).takeWhile { it == ' ' }.length.coerceAtMost(4)
            if (n == 0) return
            edit(TextFieldValue(t.substring(0, ls) + t.substring(ls + n), TextRange((pos - n).coerceAtLeast(ls))))
        } else {
            edit(TextFieldValue(t.substring(0, ls) + "    " + t.substring(ls), TextRange(pos + 4)))
        }
    }

    // ------------------------------------------------------------------ exécution

    fun rebuild() {
        runtime?.let { it.stopAll(); it.saveState() }
        val rt = Runtime(project, table, host)
        runtime = rt
    }

    fun greenFlag() {
        message = null
        rebuild()
        runtime?.greenFlag()
    }

    fun stop() { runtime?.stopAll() }

    fun save() {
        runtime?.saveState()
        store.save(project)
        saved = true
    }

    fun release() {
        runtime?.stopAll()
        host.release()
    }

    // ------------------------------------------------------------------ lutins, costumes et sons

    private fun changed() {
        saved = false
        version++
        rebuild()
    }

    fun addRobot() {
        val p = Sb3.newProject("x").sprites.first()
        p.name = freeSpriteName("Robot")
        project.sprites += p
        changed()
        select(project.all.size - 1)
    }

    fun addSpriteFromImage(bytes: ByteArray, name: String) {
        val c = costumeFrom(bytes, name, false) ?: return
        val s = SpriteModel(freeSpriteName(name), false, "")
        s.codeEdited = true
        s.costumes += c
        project.sprites += s
        changed()
        select(project.all.size - 1)
    }

    fun freeSpriteName(base: String): String {
        val names = project.sprites.map { it.name }.toSet()
        if (base !in names) return base
        var i = 2
        while ("$base$i" in names) i++
        return "$base$i"
    }

    fun renameSprite(s: SpriteModel, name: String) {
        if (s.isStage || name.isBlank()) return
        s.name = freeSpriteName(name.trim())
        changed()
    }

    fun duplicateSprite(s: SpriteModel) {
        if (s.isStage) return
        val c = SpriteModel(freeSpriteName(s.name), false, s.code)
        c.codeEdited = true
        c.costumes += s.costumes; c.sounds += s.sounds
        c.x = s.x + 20; c.y = s.y - 20; c.size = s.size; c.direction = s.direction; c.costume = s.costume
        c.rotationStyle = s.rotationStyle
        c.variables.putAll(s.variables); for ((k, v) in s.lists) c.lists[k] = ArrayList(v)
        project.sprites += c
        changed()
        select(project.all.size - 1)
    }

    fun deleteSprite(s: SpriteModel) {
        if (s.isStage) return
        project.sprites.remove(s)
        changed()
        select(min(selected, project.all.size - 1))
    }

    fun addCostume(bytes: ByteArray, name: String): Boolean {
        val c = costumeFrom(bytes, name, sprite.isStage) ?: return false
        var n = c.name
        var i = 2
        while (sprite.costumes.any { it.name == n }) n = c.name + i++
        c.name = n
        sprite.costumes += c
        sprite.costume = sprite.costumes.size - 1
        changed()
        return true
    }

    fun deleteCostume(i: Int) {
        if (sprite.costumes.size <= 1) { message = "Un lutin doit garder au moins un costume."; return }
        sprite.costumes.removeAt(i)
        sprite.costume = sprite.costume.coerceIn(0, sprite.costumes.size - 1)
        changed()
    }

    fun chooseCostume(i: Int) {
        sprite.costume = i
        runtime?.actors?.firstOrNull { it.sprite === sprite && !it.isClone }?.costume = i
        runtime?.redraw = true
        saved = false
        version++
    }

    fun addSound(bytes: ByteArray, name: String): Boolean {
        val fmt = when {
            bytes.size > 12 && String(bytes, 0, 4, Charsets.ISO_8859_1) == "RIFF" -> "wav"
            bytes.size > 3 && (String(bytes, 0, 3, Charsets.ISO_8859_1) == "ID3" ||
                ((bytes[0].toInt() and 0xFF) == 0xFF && (bytes[1].toInt() and 0xE0) == 0xE0)) -> "mp3"
            else -> { message = "Format de son non pris en charge : utilise un fichier WAV ou MP3."; return false }
        }
        val s = Sound(name, bytes, fmt, Sb3.md5(bytes))
        if (fmt == "wav" && bytes.size > 44) {
            val rate = (bytes[24].toInt() and 255) or ((bytes[25].toInt() and 255) shl 8) or ((bytes[26].toInt() and 255) shl 16)
            val bits = (bytes[34].toInt() and 255).coerceAtLeast(8)
            val ch = (bytes[22].toInt() and 255).coerceAtLeast(1)
            s.rate = rate.coerceAtLeast(1)
            s.sampleCount = (bytes.size - 44) / (bits / 8 * ch)
        } else {
            s.rate = 48000
            s.sampleCount = bytes.size / 4
        }
        sprite.sounds += s
        changed()
        return true
    }

    fun deleteSound(i: Int) {
        sprite.sounds.removeAt(i)
        changed()
    }

    fun playSound(s: Sound) {
        host.playSound(Actor(sprite, true), s)
    }

    /** Une image importée (PNG, JPEG, SVG ou autre format lisible par Android) devient un costume. */
    private fun costumeFrom(bytes: ByteArray, name: String, backdrop: Boolean): Costume? {
        val head = String(bytes, 0, min(bytes.size, 400), Charsets.UTF_8).trimStart()
        if (head.startsWith("<svg") || (head.startsWith("<?xml") && head.contains("<svg"))) {
            val c = Costume(name, bytes, "svg", 0.0, 0.0, 1, Sb3.md5(bytes))
            val wh = app.maxygame.scratchcode.engine.Images.size(c)
            c.centerX = wh[0] / 2; c.centerY = wh[1] / 2
            return c
        }
        val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        if (bmp == null) { message = "Cette image ne peut pas être lue."; return null }
        // Résolution 2 (comme Scratch) : l'image est réduite pour tenir dans la scène.
        val maxW = if (backdrop) 960 else 640
        val maxH = if (backdrop) 720 else 640
        val f = min(1.0, min(maxW.toDouble() / bmp.width, maxH.toDouble() / bmp.height))
        val scaled = if (f < 1) Bitmap.createScaledBitmap(bmp, max(1, (bmp.width * f).toInt()), max(1, (bmp.height * f).toInt()), true) else bmp
        val out = ByteArrayOutputStream()
        scaled.compress(Bitmap.CompressFormat.PNG, 100, out)
        val data = out.toByteArray()
        return Costume(name, data, "png", scaled.width / 2.0, scaled.height / 2.0, 2, Sb3.md5(data))
    }

    fun thumbnail(c: Costume): Bitmap? = CostumeBitmaps.get(c, 1f)
}
