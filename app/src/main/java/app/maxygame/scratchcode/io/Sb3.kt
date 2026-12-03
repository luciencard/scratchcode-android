package app.maxygame.scratchcode.io

import app.maxygame.scratchcode.engine.Costume
import app.maxygame.scratchcode.engine.ProjectModel
import app.maxygame.scratchcode.engine.Sound
import app.maxygame.scratchcode.engine.SpriteModel
import app.maxygame.scratchcode.lang.Decompiler
import app.maxygame.scratchcode.lang.Parser
import app.maxygame.scratchcode.lang.Table
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** Lecture et écriture des projets Scratch 3 (.sb3 = zip contenant project.json et les images / sons). */
object Sb3 {

    fun md5(d: ByteArray): String = MessageDigest.getInstance("MD5").digest(d).joinToString("") { "%02x".format(it) }

    // ------------------------------------------------------------------ lecture

    fun load(bytes: ByteArray, table: Table, name: String = "Projet"): ProjectModel {
        val files = HashMap<String, ByteArray>()
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            while (true) {
                val e = zip.nextEntry ?: break
                if (!e.isDirectory) files[e.name.substringAfterLast('/')] = zip.readBytes()
            }
        }
        val json = files["project.json"] ?: throw IllegalArgumentException("Ce fichier n'est pas un projet Scratch 3 (project.json manquant).")
        val root = JSONObject(String(json, Charsets.UTF_8))
        val targets = root.getJSONArray("targets")
        var stage: SpriteModel? = null
        val sprites = ArrayList<SpriteModel>()
        val broadcasts = HashMap<String, String>()
        for (i in 0 until targets.length()) {
            val t = targets.getJSONObject(i)
            val s = readTarget(t, files, table)
            if (s.isStage) {
                stage = s
                t.optJSONObject("broadcasts")?.let { b -> for (id in b.keys()) broadcasts[b.getString(id)] = id }
            } else sprites += s
        }
        val p = ProjectModel(name, stage ?: blankStage())
        p.sprites += sprites.sortedBy { it.layer }
        p.broadcastIds.putAll(broadcasts)
        root.optJSONArray("extensions")?.let { for (i in 0 until it.length()) p.extensions += it.getString(i) }
        p.monitorsJson = root.optJSONArray("monitors")?.toString() ?: "[]"
        return p
    }

    private fun jsonValue(v: Any?): Any = when (v) {
        is Int -> v.toDouble()
        is Long -> v.toDouble()
        is Double -> v
        is Float -> v.toDouble()
        is Boolean -> v
        null, JSONObject.NULL -> ""
        else -> v.toString()
    }

    private fun readTarget(t: JSONObject, files: Map<String, ByteArray>, table: Table): SpriteModel {
        val blocks = t.optJSONObject("blocks") ?: JSONObject()
        val dec = Decompiler(table, blocks)
        val code = dec.run()
        val s = SpriteModel(t.optString("name", "Lutin"), t.optBoolean("isStage"), code)
        s.unsupported = dec.unsupported
        s.originalBlocks = blocks.toString()
        s.originalComments = t.optJSONObject("comments")?.toString()
        t.optJSONObject("variables")?.let { v ->
            for (id in v.keys()) {
                val a = v.optJSONArray(id) ?: continue
                val n = a.optString(0)
                s.variables[n] = jsonValue(a.opt(1)); s.varIds[n] = id
            }
        }
        t.optJSONObject("lists")?.let { v ->
            for (id in v.keys()) {
                val a = v.optJSONArray(id) ?: continue
                val n = a.optString(0)
                val items = a.optJSONArray(1) ?: JSONArray()
                s.lists[n] = MutableList(items.length()) { jsonValue(items.opt(it)) }
                s.listIds[n] = id
            }
        }
        val costumes = t.optJSONArray("costumes") ?: JSONArray()
        for (i in 0 until costumes.length()) {
            val c = costumes.getJSONObject(i)
            val fmt = c.optString("dataFormat", "png").lowercase()
            val asset = c.optString("assetId")
            val md5ext = c.optString("md5ext", "$asset.$fmt")
            s.costumes += Costume(
                c.optString("name", "costume${i + 1}"), files[md5ext] ?: files["$asset.$fmt"] ?: ByteArray(0), fmt,
                c.optDouble("rotationCenterX", 0.0), c.optDouble("rotationCenterY", 0.0),
                c.optInt("bitmapResolution", 1), asset,
            )
        }
        val sounds = t.optJSONArray("sounds") ?: JSONArray()
        for (i in 0 until sounds.length()) {
            val c = sounds.getJSONObject(i)
            val fmt = c.optString("dataFormat", "wav").lowercase()
            val asset = c.optString("assetId")
            val md5ext = c.optString("md5ext", "$asset.$fmt")
            val data = files[md5ext] ?: files["$asset.$fmt"] ?: continue
            s.sounds += Sound(c.optString("name", "son${i + 1}"), data, fmt, asset).also {
                it.rate = c.optInt("rate", 48000); it.sampleCount = c.optInt("sampleCount", 0)
            }
        }
        s.costume = t.optInt("currentCostume", 0)
        s.volume = t.optDouble("volume", 100.0)
        s.layer = t.optInt("layerOrder", 0)
        if (!s.isStage) {
            s.x = t.optDouble("x", 0.0); s.y = t.optDouble("y", 0.0)
            s.size = t.optDouble("size", 100.0); s.direction = t.optDouble("direction", 90.0)
            s.visible = t.optBoolean("visible", true); s.draggable = t.optBoolean("draggable", false)
            s.rotationStyle = t.optString("rotationStyle", "all around")
        }
        return s
    }

    // ------------------------------------------------------------------ écriture

    fun save(p: ProjectModel, table: Table): ByteArray {
        val parser = Parser(table)
        val extensions = LinkedHashSet(p.extensions)
        // D'abord compiler le code de chaque lutin : cela peut créer des variables, listes ou messages.
        val compiled = HashMap<SpriteModel, JSONObject>()
        for (s in p.all) {
            val keepOriginal = !s.codeEdited && s.originalBlocks != null
            if (keepOriginal) {
                compiled[s] = JSONObject(s.originalBlocks!!)
            } else {
                val c = Compiler(table, p, s, parser.parse(s.code))
                compiled[s] = c.run()
                extensions += c.usedExtensions
            }
        }
        val targets = JSONArray()
        val assets = LinkedHashMap<String, ByteArray>()
        p.sprites.forEachIndexed { i, s -> s.layer = i + 1 }
        for (s in p.all) {
            val t = JSONObject()
            t.put("isStage", s.isStage)
            t.put("name", if (s.isStage) "Stage" else s.name)
            val vars = JSONObject()
            for ((n, v) in s.variables) vars.put(s.varIds.getOrPut(n) { Ids.random(20) }, JSONArray().put(n).put(v))
            t.put("variables", vars)
            val lists = JSONObject()
            for ((n, l) in s.lists) lists.put(s.listIds.getOrPut(n) { Ids.random(20) }, JSONArray().put(n).put(JSONArray(l)))
            t.put("lists", lists)
            val bc = JSONObject()
            if (s.isStage) for ((n, id) in p.broadcastIds) bc.put(id, n)
            t.put("broadcasts", bc)
            t.put("blocks", compiled[s])
            t.put("comments", if (!s.codeEdited && s.originalComments != null) JSONObject(s.originalComments!!) else JSONObject())
            t.put("currentCostume", s.costume.coerceIn(0, (s.costumes.size - 1).coerceAtLeast(0)))
            val cos = JSONArray()
            for (c in s.costumes) {
                val id = c.assetId.ifEmpty { md5(c.data) }
                val o = JSONObject()
                o.put("name", c.name); o.put("assetId", id); o.put("md5ext", "$id.${c.format}"); o.put("dataFormat", c.format)
                o.put("rotationCenterX", c.centerX); o.put("rotationCenterY", c.centerY)
                if (c.format != "svg") o.put("bitmapResolution", c.resolution)
                cos.put(o)
                assets["$id.${c.format}"] = c.data
            }
            t.put("costumes", cos)
            val snd = JSONArray()
            for (so in s.sounds) {
                val id = so.assetId.ifEmpty { md5(so.data) }
                val o = JSONObject()
                o.put("name", so.name); o.put("assetId", id); o.put("md5ext", "$id.${so.format}"); o.put("dataFormat", so.format)
                o.put("format", ""); o.put("rate", so.rate); o.put("sampleCount", so.sampleCount)
                snd.put(o)
                assets["$id.${so.format}"] = so.data
            }
            t.put("sounds", snd)
            t.put("volume", s.volume)
            t.put("layerOrder", if (s.isStage) 0 else s.layer)
            if (s.isStage) {
                t.put("tempo", 60); t.put("videoTransparency", 50); t.put("videoState", "on")
                t.put("textToSpeechLanguage", JSONObject.NULL)
            } else {
                t.put("visible", s.visible); t.put("x", s.x); t.put("y", s.y); t.put("size", s.size)
                t.put("direction", s.direction); t.put("draggable", s.draggable); t.put("rotationStyle", s.rotationStyle)
            }
            targets.put(t)
        }
        val root = JSONObject()
        root.put("targets", targets)
        root.put("monitors", JSONArray(p.monitorsJson))
        root.put("extensions", JSONArray(extensions.toList()))
        root.put("meta", JSONObject().put("semver", "3.0.0").put("vm", "0.2.0").put("agent", "ScratchCode Android"))

        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            zip.putNextEntry(ZipEntry("project.json"))
            zip.write(root.toString().toByteArray(Charsets.UTF_8))
            zip.closeEntry()
            for ((n, d) in assets) {
                zip.putNextEntry(ZipEntry(n)); zip.write(d); zip.closeEntry()
            }
        }
        return out.toByteArray()
    }

    // ------------------------------------------------------------------ nouveau projet

    private const val BACKDROP_SVG =
        """<svg xmlns="http://www.w3.org/2000/svg" width="480" height="360" viewBox="0 0 480 360"><rect width="480" height="360" fill="#ffffff"/></svg>"""

    /** Le lutin de départ : un petit robot orange dessiné pour ScratchCode. */
    private const val SPRITE_SVG =
        """<svg xmlns="http://www.w3.org/2000/svg" width="80" height="96" viewBox="0 0 80 96">""" +
            """<line x1="40" y1="4" x2="40" y2="16" stroke="#3a2a1a" stroke-width="4" stroke-linecap="round"/>""" +
            """<circle cx="40" cy="5" r="5" fill="#ffb020"/>""" +
            """<rect x="8" y="16" width="64" height="48" rx="16" fill="#ff8c1a" stroke="#c75f00" stroke-width="3"/>""" +
            """<circle cx="28" cy="38" r="8" fill="#fff"/><circle cx="52" cy="38" r="8" fill="#fff"/>""" +
            """<circle cx="30" cy="39" r="4" fill="#222"/><circle cx="54" cy="39" r="4" fill="#222"/>""" +
            """<path d="M30 52 Q40 58 50 52" stroke="#7a3a00" stroke-width="3" fill="none" stroke-linecap="round"/>""" +
            """<rect x="18" y="66" width="44" height="22" rx="8" fill="#ffa940" stroke="#c75f00" stroke-width="3"/>""" +
            """<rect x="22" y="86" width="12" height="8" rx="3" fill="#c75f00"/><rect x="46" y="86" width="12" height="8" rx="3" fill="#c75f00"/>""" +
            """</svg>"""

    fun blankStage(): SpriteModel {
        val st = SpriteModel("Stage", true, "")
        val d = BACKDROP_SVG.toByteArray()
        st.costumes += Costume("backdrop1", d, "svg", 240.0, 180.0, 1, md5(d))
        return st
    }

    fun newProject(name: String): ProjectModel {
        val p = ProjectModel(name, blankStage())
        p.stage.code = ""
        val s = SpriteModel("Robot", false, "when flag clicked\nsay [Bonjour !] for (2) seconds\n")
        s.codeEdited = true
        val d = SPRITE_SVG.toByteArray()
        s.costumes += Costume("robot", d, "svg", 40.0, 48.0, 1, md5(d))
        s.layer = 1
        p.sprites += s
        return p
    }

    fun spriteFromSvg(name: String, svg: ByteArray): SpriteModel {
        val s = SpriteModel(name, false, "")
        s.codeEdited = true
        val c = Costume(name.lowercase(), svg, "svg", 0.0, 0.0, 1, md5(svg))
        val wh = app.maxygame.scratchcode.engine.Images.size(c)
        c.centerX = wh[0] / 2; c.centerY = wh[1] / 2
        s.costumes += c
        return s
    }
}
