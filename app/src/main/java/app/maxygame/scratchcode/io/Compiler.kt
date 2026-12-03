package app.maxygame.scratchcode.io

import app.maxygame.scratchcode.engine.ProjectModel
import app.maxygame.scratchcode.engine.SpriteModel
import app.maxygame.scratchcode.lang.ArgSpec
import app.maxygame.scratchcode.lang.Call
import app.maxygame.scratchcode.lang.EmptyExpr
import app.maxygame.scratchcode.lang.Expr
import app.maxygame.scratchcode.lang.Lit
import app.maxygame.scratchcode.lang.MenuLit
import app.maxygame.scratchcode.lang.ParamRef
import app.maxygame.scratchcode.lang.ProcDef
import app.maxygame.scratchcode.lang.Program
import app.maxygame.scratchcode.lang.Stmt
import app.maxygame.scratchcode.lang.Table
import app.maxygame.scratchcode.lang.VarRef
import org.json.JSONArray
import org.json.JSONObject

/** Transforme le code texte d'un lutin en blocs Scratch 3 (le format de project.json). */
class Compiler(
    private val table: Table,
    private val project: ProjectModel,
    private val sprite: SpriteModel,
    private val program: Program,
) {
    val blocks = JSONObject()
    val usedExtensions = HashSet<String>()
    private var n = 0
    private val prefix = Ids.random(4)
    private var proc: ProcDef? = null

    private fun newId() = prefix + (++n).toString(36)

    fun run(): JSONObject {
        var y = 0
        for (s in program.scripts) {
            val top: String?
            if (s.proc != null) {
                top = define(s.proc)
            } else if (s.hat != null) {
                top = emitStmt(s.hat, null)
                val first = chain(s.body, top)
                blocks.getJSONObject(top).put("next", first ?: JSONObject.NULL)
            } else {
                top = chain(s.body, null)
            }
            if (top != null) {
                val b = blocks.getJSONObject(top)
                b.put("topLevel", true); b.put("x", 0); b.put("y", y)
            }
            y += 80 + 40 * count(s.body)
        }
        return blocks
    }

    private fun count(l: List<Stmt>): Int = l.sumOf { 1 + count(it.body) + count(it.body2) }

    private fun chain(list: List<Stmt>, parent: String?): String? {
        var first: String? = null
        var prev: String? = parent
        var prevIsParent = true
        for (st in list) {
            val id = emitStmt(st, prev)
            if (first == null) first = id
            if (!prevIsParent && prev != null) blocks.getJSONObject(prev).put("next", id)
            prev = id
            prevIsParent = false
        }
        return first
    }

    private fun base(opcode: String, parent: String?, shadow: Boolean = false): Pair<String, JSONObject> {
        val id = newId()
        val b = JSONObject()
        b.put("opcode", opcode)
        b.put("next", JSONObject.NULL)
        b.put("parent", parent ?: JSONObject.NULL)
        b.put("inputs", JSONObject())
        b.put("fields", JSONObject())
        b.put("shadow", shadow)
        b.put("topLevel", false)
        blocks.put(id, b)
        if (opcode.startsWith("pen_")) usedExtensions += "pen"
        return id to b
    }

    // ------------------------------------------------------------------ blocs personnalisés

    private fun argIds(pd: ProcDef) = pd.params.indices.map { "arg" + Integer.toHexString((pd.key + "#" + it).hashCode()) }

    private fun define(pd: ProcDef): String {
        val (defId, def) = base("procedures_definition", null)
        val (protoId, proto) = base("procedures_prototype", defId, shadow = true)
        def.getJSONObject("inputs").put("custom_block", JSONArray().put(1).put(protoId))
        val ids = argIds(pd)
        pd.params.forEachIndexed { i, name ->
            val bool = pd.paramKinds[i] == 'b'
            val (rid, r) = base(if (bool) "argument_reporter_boolean" else "argument_reporter_string_number", protoId, shadow = true)
            r.getJSONObject("fields").put("VALUE", JSONArray().put(name).put(JSONObject.NULL))
            proto.getJSONObject("inputs").put(ids[i], JSONArray().put(1).put(rid))
        }
        proto.put("mutation", JSONObject().apply {
            put("tagName", "mutation")
            put("children", JSONArray())
            put("proccode", pd.proccode)
            put("argumentids", JSONArray(ids).toString())
            put("argumentnames", JSONArray(pd.params).toString())
            put("argumentdefaults", JSONArray(pd.paramKinds.map { if (it == 'b') "false" else "" }).toString())
            put("warp", if (pd.warp) "true" else "false")
        })
        proc = pd
        val first = chain(pd.body, defId)
        proc = null
        def.put("next", first ?: JSONObject.NULL)
        return defId
    }

    // ------------------------------------------------------------------ instructions

    private fun emitStmt(st: Stmt, parent: String?): String {
        if (st.opcode == "procedures_call") {
            val pd = st.proc?.let { program.procs[it] }
            val (id, b) = base("procedures_call", parent)
            if (pd != null) {
                val ids = argIds(pd)
                b.put("mutation", JSONObject().apply {
                    put("tagName", "mutation")
                    put("children", JSONArray())
                    put("proccode", pd.proccode)
                    put("argumentids", JSONArray(ids).toString())
                    put("warp", if (pd.warp) "true" else "false")
                })
                pd.params.indices.forEach { i ->
                    val e = st.procArgs.getOrNull(i) ?: return@forEach
                    val kind = if (pd.paramKinds[i] == 'b') "b" else "s"
                    input(b, ids[i], ArgSpec(ids[i], kind), e, id)
                }
            }
            return id
        }
        val def = st.def ?: table.op(st.opcode)
        val opcode = if (st.opcode == "control_if" && st.body2.isNotEmpty()) "control_if_else" else st.opcode
        val (id, b) = base(opcode, parent)
        if (def != null) args(b, id, def.args, st.inputs, st.fields)
        if (def?.isC == true) {
            chain(st.body, id)?.let { b.getJSONObject("inputs").put("SUBSTACK", JSONArray().put(2).put(it)) }
            if (opcode == "control_if_else") chain(st.body2, id)?.let { b.getJSONObject("inputs").put("SUBSTACK2", JSONArray().put(2).put(it)) }
        }
        return id
    }

    private fun args(b: JSONObject, id: String, specs: Map<String, ArgSpec>, inputs: Map<String, Expr>, fields: Map<String, String>) {
        for ((name, spec) in specs) {
            if (spec.isField) {
                val v = fields[name] ?: spec.default
                val f = JSONArray().put(v)
                when (spec.kind) {
                    "var" -> f.put(varId(v))
                    "list" -> f.put(listId(v))
                    "bcf" -> f.put(broadcastId(v))
                    else -> f.put(JSONObject.NULL)
                }
                b.getJSONObject("fields").put(name, f)
            } else {
                input(b, name, spec, inputs[name], id)
            }
        }
    }

    private fun shadowType(kind: String) = when (kind) {
        "n" -> 4; "pn" -> 5; "wn" -> 6; "int" -> 7; "ang" -> 8; "col" -> 9; else -> 10
    }

    private fun input(b: JSONObject, name: String, spec: ArgSpec, e: Expr?, parent: String) {
        val inputs = b.getJSONObject("inputs")
        when (spec.kind) {
            "b" -> {
                val id = when (e) {
                    null, EmptyExpr -> null
                    else -> exprBlock(e!!, parent)
                } ?: return
                inputs.put(name, JSONArray().put(2).put(id))
            }
            "m" -> {
                val menuOp = spec.menu ?: return
                fun shadow(value: String): String {
                    val (sid, s) = base(menuOp, parent, shadow = true)
                    s.getJSONObject("fields").put(spec.menuField, JSONArray().put(value).put(JSONObject.NULL))
                    return sid
                }
                when (e) {
                    is MenuLit -> inputs.put(name, JSONArray().put(1).put(shadow(e.value)))
                    is Lit -> inputs.put(name, JSONArray().put(1).put(shadow(table.menuValue(menuOp, e.value))))
                    null, EmptyExpr -> inputs.put(name, JSONArray().put(1).put(shadow(spec.default)))
                    else -> inputs.put(name, JSONArray().put(3).put(reporter(e!!, parent)).put(shadow(spec.default)))
                }
            }
            "bc" -> {
                fun prim(n: String) = JSONArray().put(11).put(n).put(broadcastId(n))
                when (e) {
                    is MenuLit -> inputs.put(name, JSONArray().put(1).put(prim(e.value)))
                    is Lit -> inputs.put(name, JSONArray().put(1).put(prim(e.value)))
                    null, EmptyExpr -> inputs.put(name, JSONArray().put(1).put(prim("message1")))
                    else -> inputs.put(name, JSONArray().put(3).put(reporter(e!!, parent)).put(prim("message1")))
                }
            }
            else -> {
                val t = shadowType(spec.kind)
                val def = if (t == 9) "#000000" else ""
                when (e) {
                    is Lit -> inputs.put(name, JSONArray().put(1).put(JSONArray().put(t).put(e.value)))
                    is MenuLit -> inputs.put(name, JSONArray().put(1).put(JSONArray().put(t).put(e.value)))
                    null, EmptyExpr -> inputs.put(name, JSONArray().put(1).put(JSONArray().put(t).put(if (e == null) spec.default else def)))
                    else -> inputs.put(name, JSONArray().put(3).put(reporter(e!!, parent)).put(JSONArray().put(t).put(def)))
                }
            }
        }
    }

    /** Une valeur posée dans une entrée : id d'un bloc, ou primitive [12, nom, id] pour une variable. */
    private fun reporter(e: Expr, parent: String): Any = when (e) {
        is VarRef -> if (isList(e.name)) JSONArray().put(13).put(e.name).put(listId(e.name))
                     else JSONArray().put(12).put(e.name).put(varId(e.name))
        else -> exprBlock(e!!, parent) ?: JSONObject.NULL
    }

    private fun exprBlock(e: Expr, parent: String): String? = when (e) {
        is Call -> {
            val (id, b) = base(e.def.opcode, parent)
            args(b, id, e.def.args, e.inputs, e.fields)
            id
        }
        is ParamRef -> {
            val pd = proc
            val i = pd?.params?.indexOf(e.name) ?: -1
            val bool = i >= 0 && pd!!.paramKinds[i] == 'b'
            val (id, b) = base(if (bool) "argument_reporter_boolean" else "argument_reporter_string_number", parent)
            b.getJSONObject("fields").put("VALUE", JSONArray().put(e.name).put(JSONObject.NULL))
            id
        }
        is VarRef -> {
            val list = isList(e.name)
            val (id, b) = base(if (list) "data_listcontents" else "data_variable", parent)
            b.getJSONObject("fields").put(if (list) "LIST" else "VARIABLE",
                JSONArray().put(e.name).put(if (list) listId(e.name) else varId(e.name)))
            id
        }
        is Lit, is MenuLit -> {
            // Une valeur fixe dans une condition : « <(1) = (1)> » plutôt qu'un texte seul.
            val (id, b) = base("operator_equals", parent)
            val v = if (e is Lit) e.value else (e as MenuLit).value
            b.getJSONObject("inputs").put("OPERAND1", JSONArray().put(1).put(JSONArray().put(10).put(v)))
            b.getJSONObject("inputs").put("OPERAND2", JSONArray().put(1).put(JSONArray().put(10).put("true")))
            id
        }
        EmptyExpr -> null
    }

    // ------------------------------------------------------------------ variables, listes, messages

    private fun isList(name: String) =
        (sprite.lists.containsKey(name) || project.stage.lists.containsKey(name)) &&
            !(sprite.variables.containsKey(name) || project.stage.variables.containsKey(name))

    private fun varId(name: String): String {
        if (sprite.variables.containsKey(name)) return sprite.varIds.getOrPut(name) { Ids.random(20) }
        if (!project.stage.variables.containsKey(name)) project.stage.variables[name] = 0.0
        return project.stage.varIds.getOrPut(name) { Ids.random(20) }
    }

    private fun listId(name: String): String {
        if (sprite.lists.containsKey(name)) return sprite.listIds.getOrPut(name) { Ids.random(20) }
        if (!project.stage.lists.containsKey(name)) project.stage.lists[name] = ArrayList()
        return project.stage.listIds.getOrPut(name) { Ids.random(20) }
    }

    private fun broadcastId(name: String) = project.broadcastIds.getOrPut(name) { Ids.random(20) }
}

object Ids {
    private const val CHARS = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789!#%()*+,-./:;=?@[]^_`{|}~"
    fun random(n: Int) = buildString { repeat(n) { append(CHARS[kotlin.random.Random.nextInt(CHARS.length)]) } }
}
