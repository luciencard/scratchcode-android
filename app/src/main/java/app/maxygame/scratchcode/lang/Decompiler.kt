package app.maxygame.scratchcode.lang

import org.json.JSONArray
import org.json.JSONObject

/** Transforme les blocs d'un .sb3 (project.json) en code texte ScratchCode. */
class Decompiler(private val table: Table, private val blocks: JSONObject) {
    /** Vrai si un bloc n'a pas pu être écrit en texte (extension non prise en charge…). */
    var unsupported = false
        private set

    private val number = Regex("""^-?(\d+\.?\d*|\.\d+)([eE][-+]?\d+)?$""")

    fun run(): String {
        val tops = ArrayList<Pair<String, JSONObject>>()
        for (id in blocks.keys()) {
            val b = blocks.optJSONObject(id) ?: continue
            if (b.optBoolean("topLevel") && !b.optBoolean("shadow")) tops += id to b
        }
        tops.sortWith(compareBy({ if (it.second.optString("opcode") == "procedures_definition") 0 else 1 }, { it.second.optDouble("y", 0.0) }, { it.second.optDouble("x", 0.0) }))
        val scripts = ArrayList<String>()
        for ((id, b) in tops) {
            val def = table.op(b.optString("opcode"))
            if (def != null && def.isExpression) continue // reporter isolé : rien à exécuter
            val out = StringBuilder()
            stack(id, 0, out)
            if (out.isNotBlank()) scripts += out.toString().trimEnd()
        }
        return scripts.joinToString("\n\n") + if (scripts.isEmpty()) "" else "\n"
    }

    private fun block(id: String?): JSONObject? = id?.let { blocks.optJSONObject(it) }

    private fun stack(first: String?, indent: Int, out: StringBuilder) {
        var id = first
        var guard = 0
        while (id != null && guard++ < 100000) {
            val b = block(id) ?: break
            statement(b, indent, out)
            id = b.optString("next").takeIf { it.isNotEmpty() && !b.isNull("next") }
        }
    }

    private fun line(indent: Int, text: String, out: StringBuilder) {
        repeat(indent) { out.append("    ") }
        out.append(text).append('\n')
    }

    private fun statement(b: JSONObject, indent: Int, out: StringBuilder) {
        when (val op = b.optString("opcode")) {
            "procedures_definition" -> {
                val proto = block(inputBlockId(b, "custom_block"))
                val m = proto?.optJSONObject("mutation")
                if (m == null) { unsupported = true; return }
                val names = JSONArray(m.optString("argumentnames", "[]"))
                val warp = m.opt("warp").toString() == "true"
                var i = 0
                val label = Regex("%[sbn]").replace(m.optString("proccode")) { r ->
                    val n = names.optString(i++, "")
                    if (r.value == "%b") "<$n>" else "($n)"
                }
                line(indent, (if (warp) "define! " else "define ") + label, out)
            }
            "procedures_call" -> {
                val m = b.optJSONObject("mutation")
                if (m == null) { unsupported = true; return }
                val ids = JSONArray(m.optString("argumentids", "[]"))
                var i = 0
                val text = Regex("%[sbn]").replace(m.optString("proccode")) { r ->
                    val aid = ids.optString(i++, "")
                    valueOf(b, aid, if (r.value == "%b") '<' else '(', if (r.value == "%b") "b" else "s")
                }
                line(indent, text, out)
            }
            else -> {
                val def = table.op(op)
                if (def == null) {
                    unsupported = true
                    line(indent, "// bloc non pris en charge : $op", out)
                    return
                }
                line(indent, fill(def, b), out)
                if (def.isC) {
                    stack(inputBlockId(b, "SUBSTACK"), indent + 1, out)
                    if (op == "control_if_else") {
                        line(indent, "else", out)
                        stack(inputBlockId(b, "SUBSTACK2"), indent + 1, out)
                    }
                    if (op != "control_forever") line(indent, "end", out)
                }
            }
        }
    }

    private fun inputBlockId(b: JSONObject, name: String): String? {
        val a = b.optJSONObject("inputs")?.optJSONArray(name) ?: return null
        val v = a.opt(1)
        return if (v is String) v else null
    }

    private fun fill(def: BlockDef, b: JSONObject): String {
        val tpl = def.templates[0]
        val sb = StringBuilder()
        for (p in tpl.parts) {
            if (sb.isNotEmpty()) sb.append(' ')
            when (p) {
                is Template.Word -> sb.append(p.text)
                is Template.Slot -> sb.append(slot(def, b, p))
            }
        }
        return sb.toString()
    }

    private fun slot(def: BlockDef, b: JSONObject, slot: Template.Slot): String {
        val spec = def.args[slot.name]
        val fields = b.optJSONObject("fields")
        if (spec != null && spec.isField || (fields?.has(slot.name) == true && b.optJSONObject("inputs")?.has(slot.name) != true)) {
            val raw = fields?.optJSONArray(slot.name)?.optString(0) ?: spec?.default ?: ""
            val label = if (spec?.kind == "f") table.menuLabel(spec.menu, raw) else raw
            return "[$label v]"
        }
        return valueOf(b, slot.name, slot.bracket, spec?.kind ?: "s", spec)
    }

    /** Une entrée : nombre, texte, menu, variable ou bloc imbriqué. */
    private fun valueOf(b: JSONObject, name: String, bracket: Char, kind: String, spec: ArgSpec? = null): String {
        val input = b.optJSONObject("inputs")?.optJSONArray(name)
        if (input == null) return empty(bracket, kind)
        val v = input.opt(1)
        return when (v) {
            is JSONArray -> primitive(v, kind)
            is String -> {
                val child = block(v) ?: return empty(bracket, kind)
                if (child.optBoolean("shadow") && table.op(child.optString("opcode")) == null &&
                    !child.optString("opcode").startsWith("argument_reporter")) {
                    menu(child, spec)
                } else expr(child)
            }
            else -> empty(bracket, kind)
        }
    }

    private fun empty(bracket: Char, kind: String) = when {
        kind == "b" || bracket == '<' -> "<>"
        kind == "s" -> "[]"
        else -> "()"
    }

    private fun primitive(p: JSONArray, kind: String): String {
        val type = p.optInt(0)
        val value = p.opt(1)?.toString() ?: ""
        return when (type) {
            4, 5, 6, 7, 8 -> if (value.isEmpty() || number.matches(value.trim())) "($value)" else "[${text(value)}]"
            9 -> "($value)"
            10 -> if (value.isNotEmpty() && number.matches(value.trim()) && kind != "s") "($value)" else "[${text(value)}]"
            11 -> "(${p.optString(1)} v)"
            12, 13 -> "(${p.optString(1)})"
            else -> "[${text(value)}]"
        }
    }

    /** Un texte entre crochets ne doit pas contenir de crochet fermant isolé. */
    private fun text(s: String): String {
        var depth = 0
        val sb = StringBuilder()
        for (c in s.replace("\n", " ")) {
            when (c) {
                '[' -> { depth++; sb.append(c) }
                ']' -> if (depth > 0) { depth--; sb.append(c) } else sb.append(')')
                else -> sb.append(c)
            }
        }
        repeat(depth) { sb.append(']') }
        return sb.toString()
    }

    private fun menu(shadow: JSONObject, spec: ArgSpec?): String {
        val f = shadow.optJSONObject("fields") ?: return "()"
        val key = f.keys().asSequence().firstOrNull() ?: return "()"
        val raw = f.optJSONArray(key)?.optString(0) ?: ""
        return "(${table.menuLabel(spec?.menu ?: shadow.optString("opcode"), raw)} v)"
    }

    private fun expr(b: JSONObject): String {
        val op = b.optString("opcode")
        when (op) {
            "argument_reporter_string_number" -> return "(${b.optJSONObject("fields")?.optJSONArray("VALUE")?.optString(0) ?: ""})"
            "argument_reporter_boolean" -> return "<${b.optJSONObject("fields")?.optJSONArray("VALUE")?.optString(0) ?: ""}>"
            "data_variable" -> return "(${b.optJSONObject("fields")?.optJSONArray("VARIABLE")?.optString(0) ?: ""})"
            "data_listcontents" -> return "(${b.optJSONObject("fields")?.optJSONArray("LIST")?.optString(0) ?: ""})"
        }
        val def = table.op(op)
        if (def == null) { unsupported = true; return "()" }
        val t = fill(def, b)
        return if (def.shape == Shape.BOOLEAN) "<$t>" else "($t)"
    }
}
