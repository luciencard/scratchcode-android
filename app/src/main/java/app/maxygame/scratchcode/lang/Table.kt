package app.maxygame.scratchcode.lang

import org.json.JSONArray
import org.json.JSONObject

/** Forme d'un bloc Scratch. */
enum class Shape {
    STACK, REPORTER, BOOLEAN, HAT, C, C2, CAP;

    companion object {
        fun of(s: String) = when (s) {
            "reporter" -> REPORTER
            "boolean" -> BOOLEAN
            "hat" -> HAT
            "c" -> C
            "c2" -> C2
            "cap" -> CAP
            else -> STACK
        }
    }
}

/**
 * Une entrée d'un bloc, telle que la table de l'éditeur web la décrit :
 * n:10 nombre, s:texte, ang/int/pn/wn nombres, b condition, m:menuOpcode:CHAMP:défaut menu en entrée,
 * f:MENU:défaut champ, var/list/bcf variable, liste ou message en champ, bc message en entrée, col couleur.
 */
class ArgSpec(val name: String, raw: String) {
    val kind: String
    val menu: String?
    val default: String
    /** Pour une entrée menu (m) : le nom du champ dans le bloc menu (ex. « TO » pour motion_goto_menu). */
    val menuField: String

    init {
        val p = raw.split(":")
        kind = p[0]
        when (kind) {
            "m" -> { menu = p.getOrNull(1); menuField = p.getOrElse(2) { name }; default = p.getOrElse(3) { "" } }
            "f" -> { menu = p.getOrNull(1); menuField = name; default = p.drop(2).joinToString(":") }
            else -> { menu = null; menuField = name; default = p.drop(1).joinToString(":") }
        }
    }

    val isField: Boolean get() = kind == "f" || kind == "var" || kind == "list" || kind == "bcf"
}

/** Un modèle de texte, ex. « move (STEPS) steps ». */
class Template(val raw: String) {
    sealed interface Part
    data class Word(val text: String) : Part
    data class Slot(val name: String, val bracket: Char) : Part

    val parts: List<Part>
    /** Clé de recherche : mots en minuscules sans espaces, chaque entrée remplacée par §. */
    val key: String
    val slots: List<Slot>

    init {
        val out = ArrayList<Part>()
        val word = StringBuilder()
        fun flush() {
            val w = word.toString().trim()
            if (w.isNotEmpty()) w.split(Regex("\\s+")).forEach { out += Word(it) }
            word.clear()
        }
        var i = 0
        while (i < raw.length) {
            val c = raw[i]
            val close = when (c) { '(' -> ')'; '[' -> ']'; '<' -> '>'; else -> null }
            if (close != null) {
                val j = raw.indexOf(close, i + 1)
                if (j > i) {
                    val inner = raw.substring(i + 1, j)
                    if (inner.matches(Regex("[A-Z0-9_]+"))) {
                        flush(); out += Slot(inner, c); i = j + 1; continue
                    }
                }
            }
            word.append(c); i++
        }
        flush()
        parts = out
        slots = out.filterIsInstance<Slot>()
        key = out.joinToString("") { if (it is Slot) "§" else (it as Word).text.lowercase() }
    }
}

class BlockDef(
    val opcode: String,
    val shape: Shape,
    val category: String,
    val templates: List<Template>,
    val args: Map<String, ArgSpec>,
    val hidden: Boolean,
    val isCap: Boolean,
) {
    val isC: Boolean get() = shape == Shape.C || shape == Shape.C2
    val isExpression: Boolean get() = shape == Shape.REPORTER || shape == Shape.BOOLEAN
}

/** La table des blocs (assets/blocks.json, extraite de l'éditeur web pour avoir exactement la même syntaxe). */
class Table(json: String) {
    val defs = ArrayList<BlockDef>()
    val menus = HashMap<String, List<Pair<String, String>>>()
    private val index = HashMap<String, MutableList<Pair<BlockDef, Template>>>()
    private val byOpcode = HashMap<String, BlockDef>()

    init {
        val root = JSONObject(json)
        val blocks = root.getJSONArray("blocks")
        for (k in 0 until blocks.length()) {
            val o = blocks.getJSONObject(k)
            val ta = o.getJSONArray("templates")
            val templates = (0 until ta.length()).map { Template(ta.getString(it)) }
            val ao = o.optJSONObject("args") ?: JSONObject()
            val args = LinkedHashMap<String, ArgSpec>()
            for (n in ao.keys()) args[n] = ArgSpec(n, ao.getString(n))
            val def = BlockDef(
                o.getString("opcode"), Shape.of(o.getString("shape")), o.optString("cat"),
                templates, args, o.optBoolean("hidden"), o.optBoolean("isCap"),
            )
            defs += def
            byOpcode[def.opcode] = def
            for (t in templates) {
                index.getOrPut(t.key) { ArrayList() } += def to t
                // « set size to (50) » sans « % » : accepté aussi
                if (t.key.endsWith("%")) index.getOrPut(t.key.dropLast(1)) { ArrayList() } += def to t
            }
        }
        val mo = root.optJSONObject("menus") ?: JSONObject()
        for (n in mo.keys()) {
            val a = mo.getJSONArray(n)
            val list = ArrayList<Pair<String, String>>()
            for (x in 0 until a.length()) {
                val v = a.get(x)
                if (v is JSONArray) list += v.getString(0) to v.getString(1) else list += v.toString() to v.toString()
            }
            menus[n] = list
        }
    }

    fun find(key: String): List<Pair<BlockDef, Template>> = index[key].orEmpty()
    fun op(opcode: String): BlockDef? = byOpcode[opcode]

    /** Libellé d'un menu (« edge ») vers sa valeur Scratch (« _edge_ »). */
    fun menuValue(menu: String?, label: String): String {
        val list = menus[menu ?: return label] ?: return label
        return list.firstOrNull { it.first.equals(label, ignoreCase = true) && !it.first.startsWith("@") }?.second ?: label
    }

    /** Valeur Scratch (« _edge_ ») vers son libellé (« edge »). */
    fun menuLabel(menu: String?, value: String): String {
        val list = menus[menu ?: return value] ?: return value
        return list.firstOrNull { it.second == value && !it.first.startsWith("@") }?.first ?: value
    }

    /** Vrai si une valeur fait partie d'un menu fixe (sert à départager deux blocs au même texte). */
    fun menuHas(menu: String?, label: String): Boolean? {
        val list = menus[menu ?: return null] ?: return null
        if (list.any { it.first.startsWith("@") }) return null
        return list.any { it.first.equals(label, true) || it.second.equals(label, true) }
    }
}
