package app.maxygame.scratchcode

import android.content.Context
import app.maxygame.scratchcode.engine.ProjectModel
import app.maxygame.scratchcode.io.Sb3
import app.maxygame.scratchcode.lang.Table
import java.io.File

/** Les projets enregistrés dans l'app (un fichier .sb3 par projet, dans la mémoire interne). */
class ProjectStore(context: Context) {
    val dir = File(context.filesDir, "projets").apply { mkdirs() }
    val table: Table by lazy { Table(context.assets.open("blocks.json").bufferedReader().use { it.readText() }) }

    data class Entry(val name: String, val file: File, val modified: Long, val size: Long)

    fun list(): List<Entry> = (dir.listFiles { f -> f.name.endsWith(".sb3") } ?: emptyArray())
        .map { Entry(it.name.removeSuffix(".sb3"), it, it.lastModified(), it.length()) }
        .sortedByDescending { it.modified }

    fun file(name: String) = File(dir, safe(name) + ".sb3")

    fun safe(name: String) = name.replace(Regex("""[\\/:*?"<>|\n\r\t]"""), "_").trim().ifEmpty { "Projet" }.take(80)

    /** Un nom libre : « Projet », « Projet 2 »… */
    fun freeName(base: String): String {
        val b = safe(base)
        if (!file(b).exists()) return b
        var i = 2
        while (file("$b $i").exists()) i++
        return "$b $i"
    }

    fun load(name: String): ProjectModel = Sb3.load(file(name).readBytes(), table, name)

    fun save(p: ProjectModel) {
        val bytes = Sb3.save(p, table)
        val f = file(p.name)
        val tmp = File(dir, f.name + ".tmp")
        tmp.writeBytes(bytes)
        if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f) }
    }

    fun importBytes(bytes: ByteArray, suggested: String): String {
        val name = freeName(suggested.removeSuffix(".sb3"))
        Sb3.load(bytes, table, name) // vérifie que c'est bien un projet Scratch 3
        file(name).writeBytes(bytes)
        return name
    }

    fun rename(old: String, new: String): String {
        val n = freeName(new)
        file(old).renameTo(file(n))
        return n
    }

    fun delete(name: String) { file(name).delete() }
}
