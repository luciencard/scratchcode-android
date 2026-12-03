package app.maxygame.scratchcode.engine

import app.maxygame.scratchcode.lang.ArgSpec
import app.maxygame.scratchcode.lang.Call
import app.maxygame.scratchcode.lang.CodeError
import app.maxygame.scratchcode.lang.EmptyExpr
import app.maxygame.scratchcode.lang.Expr
import app.maxygame.scratchcode.lang.Lit
import app.maxygame.scratchcode.lang.MenuLit
import app.maxygame.scratchcode.lang.ParamRef
import app.maxygame.scratchcode.lang.Parser
import app.maxygame.scratchcode.lang.Program
import app.maxygame.scratchcode.lang.Script
import app.maxygame.scratchcode.lang.Stmt
import app.maxygame.scratchcode.lang.Table
import app.maxygame.scratchcode.lang.VarRef
import java.util.Calendar
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.round
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/** Ce que le moteur demande à l'appareil : sons, dessin au stylo, horloge. Tout est facultatif (tests). */
interface Host {
    fun playSound(actor: Actor, sound: Sound): Playing? = null
    fun stopSounds() {}
    fun penLine(x1: Double, y1: Double, x2: Double, y2: Double, argb: Int, size: Double) {}
    fun penStamp(actor: Actor) {}
    fun penClear() {}
    fun now(): Long = System.nanoTime() / 1_000_000
    fun runtimeError(sprite: String, line: Int, message: String) {}
}

interface Playing { val done: Boolean; fun stop() }

/** Une variable ou une liste affichée sur la scène. */
class Monitor(val owner: Actor?, val name: String, val isList: Boolean)

class VmThread(val actor: Actor, val script: Script) {
    lateinit var iter: Iterator<Unit>
    var done = false
    var sleeping = false
    var warpStart = 0L
}

internal class StopThis : RuntimeException(null, null, false, false)

internal class Ctx(val t: VmThread, val params: Map<String, Any>, val warp: Boolean, val inProc: Boolean) {
    val actor get() = t.actor
}

/**
 * Le moteur : exécute les scripts de tous les lutins, 30 images par seconde, comme Scratch.
 * Chaque script est une suite Kotlin (`sequence`) qui rend la main à chaque image (fin de boucle, attente…).
 */
class Runtime(val project: ProjectModel, val table: Table, val host: Host = object : Host {}) {
    val programs = HashMap<SpriteModel, Program>()
    val errors = ArrayList<Pair<String, CodeError>>()
    val stage = Actor(project.stage, false)
    /** Les lutins dans l'ordre d'affichage (le premier est tout au fond). */
    val layers = ArrayList<Actor>()
    val threads = ArrayList<VmThread>()
    val monitors = LinkedHashMap<String, Monitor>()
    val keys = HashSet<String>()
    var mouseX = 0.0
    var mouseY = 0.0
    var mouseDown = false
    var question: String? = null
    var answer = ""
    private var pendingAnswer: String? = null
    private var asker: VmThread? = null
    var running = false
        private set
    /** Mis à vrai quand quelque chose de visible a changé : l'écran doit être redessiné. */
    var redraw = true
    var cloneCount = 0
    private var timerStart = host.now()
    private val greaterThanState = HashMap<Pair<Actor, Script>, Boolean>()
    private val playing = HashMap<Actor, MutableList<Playing>>()
    private val rnd = Random(System.nanoTime())

    init {
        val parser = Parser(table)
        for (s in project.all) {
            val p = parser.parse(s.code)
            programs[s] = p
            for (e in p.errors) errors += s.name to e
        }
        for (s in project.sprites.sortedBy { it.layer }) layers += Actor(s, false)
    }

    val actors: List<Actor> get() = listOf(stage) + layers

    fun original(name: String): Actor? = layers.firstOrNull { !it.isClone && it.name == name }

    // ------------------------------------------------------------------ contrôle

    fun greenFlag() {
        stopAll()
        timerStart = host.now()
        running = true
        for (a in actors.toList()) startHats(a) { it.opcode == "event_whenflagclicked" }
    }

    fun stopAll() {
        threads.clear()
        host.stopSounds()
        playing.clear()
        layers.removeAll { it.isClone }
        cloneCount = 0
        for (a in actors) { a.say = null; a.effects.clear(); a.soundEffects.clear() }
        question = null; asker = null
        running = false
        redraw = true
    }

    fun keyDown(key: String) {
        keys.add(key)
        for (a in actors.toList()) startHats(a) {
            it.opcode == "event_whenkeypressed" && (it.fields["KEY_OPTION"].let { k -> k == key || k == "any" })
        }
    }

    fun keyUp(key: String) { keys.remove(key) }

    /** Toucher la scène : lance « quand ce lutin est cliqué » sur le lutin du dessus, sinon « quand la scène est cliquée ». */
    fun tap(x: Double, y: Double) {
        val hit = layers.asReversed().firstOrNull { it.visible && it.bounds().contains(x, y) }
        if (hit != null) startHats(hit) { it.opcode == "event_whenthisspriteclicked" }
        else startHats(stage) { it.opcode == "event_whenstageclicked" }
    }

    fun spriteAt(x: Double, y: Double): Actor? = layers.asReversed().firstOrNull { it.visible && it.bounds().contains(x, y) }

    fun submitAnswer(text: String) { pendingAnswer = text }

    fun broadcast(name: String): List<VmThread> {
        val out = ArrayList<VmThread>()
        for (a in actors.toList()) out += startHats(a) {
            it.opcode == "event_whenbroadcastreceived" && it.fields["BROADCAST_OPTION"].equals(name, ignoreCase = true)
        }
        return out
    }

    private fun startHats(a: Actor, match: (Stmt) -> Boolean): List<VmThread> {
        if (a.removed) return emptyList()
        val p = programs[a.sprite] ?: return emptyList()
        val out = ArrayList<VmThread>()
        for (s in p.scripts) {
            val h = s.hat ?: continue
            if (!match(h)) continue
            if (h.opcode == "control_start_as_clone" && !a.isClone) continue
            // Un script déjà en cours est relancé depuis le début (comme dans Scratch).
            threads.removeAll { it.actor === a && it.script === s }
            out += startThread(a, s)
        }
        if (out.isNotEmpty()) running = true
        return out
    }

    private fun startThread(a: Actor, s: Script): VmThread {
        val t = VmThread(a, s)
        t.iter = sequence {
            try {
                execList(s.body, Ctx(t, emptyMap(), false, false))
            } catch (_: StopThis) {
            }
        }.iterator()
        threads += t
        return t
    }

    /** Une image : fait avancer tous les scripts, jusqu'à ce que l'écran doive être redessiné. */
    fun tick() {
        checkGreaterThan()
        val start = host.now()
        redraw = false
        do {
            var active = false
            for (t in threads.toList()) {
                if (t.done) continue
                if (t.actor.removed) { t.done = true; continue }
                try {
                    if (t.iter.hasNext()) t.iter.next() else t.done = true
                } catch (e: StopThis) {
                    t.done = true
                } catch (e: Throwable) {
                    t.done = true
                    host.runtimeError(t.actor.name, 0, e.message ?: e.toString())
                }
                if (!t.done && !t.sleeping) active = true
            }
            threads.removeAll { it.done }
        } while (active && !redraw && host.now() - start < 25)
    }

    private fun checkGreaterThan() {
        for (a in actors) {
            val p = programs[a.sprite] ?: continue
            for (s in p.scripts) {
                val h = s.hat ?: continue
                if (h.opcode != "event_whengreaterthan") continue
                val which = h.fields["WHENGREATERTHANMENU"] ?: "TIMER"
                val v = V.num(h.inputs["VALUE"]?.let { e -> (e as? Lit)?.value } ?: "10")
                val now = (if (which == "TIMER") timer() else 0.0) > v
                val key = a to s
                if (now && greaterThanState[key] != true) {
                    threads.removeAll { it.actor === a && it.script === s }
                    startThread(a, s); running = true
                }
                greaterThanState[key] = now
            }
        }
    }

    fun timer() = (host.now() - timerStart) / 1000.0

    // ------------------------------------------------------------------ exécution

    private suspend fun SequenceScope<Unit>.frame(c: Ctx) {
        if (c.warp && host.now() - c.t.warpStart < 500) return
        yield(Unit)
        c.t.warpStart = host.now()
    }

    private suspend fun SequenceScope<Unit>.sleepUntil(c: Ctx, cond: () -> Boolean) {
        while (!cond()) {
            c.t.sleeping = true
            yield(Unit)
            c.t.sleeping = false
        }
    }

    private suspend fun SequenceScope<Unit>.waitSecs(c: Ctx, secs: Double) {
        val end = host.now() + (secs * 1000).toLong()
        redraw = true
        c.t.sleeping = true
        yield(Unit)
        c.t.sleeping = false
        sleepUntil(c) { host.now() >= end }
    }

    private suspend fun SequenceScope<Unit>.execList(list: List<Stmt>, c: Ctx) {
        for (st in list) exec(st, c)
    }

    private suspend fun SequenceScope<Unit>.exec(st: Stmt, c: Ctx) {
        val a = c.actor
        if (a.removed) throw StopThis()
        when (st.opcode) {
            // --- contrôle
            "control_forever" -> while (true) { execList(st.body, c); frame(c) }
            "control_repeat" -> {
                var n = round(num(st, "TIMES", c)).toLong()
                while (n-- > 0) { execList(st.body, c); frame(c) }
            }
            "control_repeat_until" -> while (!bool(st, "CONDITION", c)) { execList(st.body, c); frame(c) }
            "control_while" -> while (bool(st, "CONDITION", c)) { execList(st.body, c); frame(c) }
            "control_if" -> if (bool(st, "CONDITION", c)) execList(st.body, c) else execList(st.body2, c)
            "control_if_else" -> if (bool(st, "CONDITION", c)) execList(st.body, c) else execList(st.body2, c)
            "control_wait" -> waitSecs(c, num(st, "DURATION", c))
            "control_wait_until" -> sleepUntil(c) { bool(st, "CONDITION", c) }
            "control_stop" -> when (field(st, "STOP_OPTION")) {
                "all" -> { stopAll(); throw StopThis() }
                "other scripts in sprite", "other scripts in stage" ->
                    threads.forEach { if (it.actor === a && it !== c.t) it.done = true }
                else -> throw StopThis()
            }
            "control_create_clone_of" -> {
                val which = str(st, "CLONE_OPTION", c)
                val src = if (which == "_myself_" || which == "myself") a else original(which)
                if (src != null && !src.isStage) makeClone(src)
            }
            "control_delete_this_clone" -> if (a.isClone) { removeClone(a); throw StopThis() }

            // --- événements
            "event_broadcast" -> broadcast(str(st, "BROADCAST_INPUT", c))
            "event_broadcastandwait" -> {
                val started = broadcast(str(st, "BROADCAST_INPUT", c))
                frame(c)
                sleepUntil(c) { started.all { it.done } }
            }

            // --- mouvement
            "motion_movesteps" -> {
                val n = num(st, "STEPS", c)
                val r = Math.toRadians(90 - a.direction)
                moveTo(a, a.x + n * cos(r), a.y + n * sin(r))
            }
            "motion_turnright" -> setDirection(a, a.direction + num(st, "DEGREES", c))
            "motion_turnleft" -> setDirection(a, a.direction - num(st, "DEGREES", c))
            "motion_goto" -> target(a, str(st, "TO", c))?.let { moveTo(a, it.first, it.second) }
            "motion_gotoxy" -> moveTo(a, num(st, "X", c), num(st, "Y", c))
            "motion_glideto" -> target(a, str(st, "TO", c))?.let { glide(c, num(st, "SECS", c), it.first, it.second) }
            "motion_glidesecstoxy" -> glide(c, num(st, "SECS", c), num(st, "X", c), num(st, "Y", c))
            "motion_pointindirection" -> setDirection(a, num(st, "DIRECTION", c))
            "motion_pointtowards" -> {
                val to = str(st, "TOWARDS", c)
                val p = if (to == "_random_") null else target(a, to)
                if (p == null) setDirection(a, rnd.nextInt(-179, 181).toDouble())
                else {
                    val dx = p.first - a.x; val dy = p.second - a.y
                    if (dx != 0.0 || dy != 0.0) setDirection(a, 90 - Math.toDegrees(atan2(dy, dx)))
                }
            }
            "motion_changexby" -> moveTo(a, a.x + num(st, "DX", c), a.y)
            "motion_setx" -> moveTo(a, num(st, "X", c), a.y)
            "motion_changeyby" -> moveTo(a, a.x, a.y + num(st, "DY", c))
            "motion_sety" -> moveTo(a, a.x, num(st, "Y", c))
            "motion_ifonedgebounce" -> bounce(a)
            "motion_setrotationstyle" -> { a.rotationStyle = field(st, "STYLE"); redraw = true }

            // --- apparence
            "looks_say", "looks_think" -> speak(a, str(st, "MESSAGE", c), st.opcode == "looks_think")
            "looks_sayforsecs", "looks_thinkforsecs" -> {
                val id = speak(a, str(st, "MESSAGE", c), st.opcode == "looks_thinkforsecs")
                waitSecs(c, num(st, "SECS", c))
                if (a.sayId == id) { a.say = null; redraw = true }
            }
            "looks_switchcostumeto" -> setCostume(a, value(st, "COSTUME", c))
            "looks_nextcostume" -> setCostume(a, a.costume + 2.0)
            "looks_switchbackdropto" -> switchBackdrop(value(st, "BACKDROP", c))
            "looks_switchbackdroptoandwait" -> {
                val started = switchBackdrop(value(st, "BACKDROP", c))
                frame(c)
                sleepUntil(c) { started.all { it.done } }
            }
            "looks_nextbackdrop" -> switchBackdrop(stage.costume + 2.0)
            "looks_changesizeby" -> setSize(a, a.size + num(st, "CHANGE", c))
            "looks_setsizeto" -> setSize(a, num(st, "SIZE", c))
            "looks_changeeffectby" -> {
                val e = field(st, "EFFECT").uppercase()
                a.effects[e] = clampEffect(e, (a.effects[e] ?: 0.0) + num(st, "CHANGE", c)); redraw = true
            }
            "looks_seteffectto" -> {
                val e = field(st, "EFFECT").uppercase()
                a.effects[e] = clampEffect(e, num(st, "VALUE", c)); redraw = true
            }
            "looks_cleargraphiceffects" -> { a.effects.clear(); redraw = true }
            "looks_show" -> { a.visible = true; redraw = true }
            "looks_hide" -> { a.visible = false; redraw = true }
            "looks_gotofrontback" -> if (!a.isStage) {
                layers.remove(a)
                if (field(st, "FRONT_BACK") == "back") layers.add(0, a) else layers.add(a)
                redraw = true
            }
            "looks_goforwardbackwardlayers" -> if (!a.isStage) {
                val n = num(st, "NUM", c).toInt() * (if (field(st, "FORWARD_BACKWARD") == "backward") -1 else 1)
                val i = layers.indexOf(a)
                layers.removeAt(i)
                layers.add((i + n).coerceIn(0, layers.size), a)
                redraw = true
            }

            // --- son
            "sound_play" -> findSound(a, value(st, "SOUND_MENU", c))?.let { startSound(a, it) }
            "sound_playuntildone" -> findSound(a, value(st, "SOUND_MENU", c))?.let { s ->
                val p = startSound(a, s)
                if (p != null) sleepUntil(c) { p.done }
            }
            "sound_stopallsounds" -> { host.stopSounds(); playing.clear() }
            "sound_changeeffectby" -> {
                val e = field(st, "EFFECT").uppercase()
                a.soundEffects[e] = clampSound(e, (a.soundEffects[e] ?: 0.0) + num(st, "VALUE", c))
            }
            "sound_seteffectto" -> {
                val e = field(st, "EFFECT").uppercase()
                a.soundEffects[e] = clampSound(e, num(st, "VALUE", c))
            }
            "sound_cleareffects" -> a.soundEffects.clear()
            "sound_changevolumeby" -> a.volume = (a.volume + num(st, "VOLUME", c)).coerceIn(0.0, 100.0)
            "sound_setvolumeto" -> a.volume = num(st, "VOLUME", c).coerceIn(0.0, 100.0)

            // --- capteurs
            "sensing_askandwait" -> {
                sleepUntil(c) { asker == null }
                asker = c.t
                val q = str(st, "QUESTION", c)
                if (!a.isStage && a.visible) { speak(a, q, false); question = "" } else question = q
                pendingAnswer = null
                redraw = true
                sleepUntil(c) { pendingAnswer != null }
                answer = pendingAnswer ?: ""
                pendingAnswer = null
                question = null
                if (!a.isStage) a.say = null
                asker = null
                redraw = true
            }
            "sensing_setdragmode" -> a.draggable = field(st, "DRAG_MODE") == "draggable"
            "sensing_resettimer" -> timerStart = host.now()

            // --- variables et listes
            "data_setvariableto" -> setVar(a, field(st, "VARIABLE"), value(st, "VALUE", c))
            "data_changevariableby" -> {
                val n = field(st, "VARIABLE")
                setVar(a, n, V.num(getVar(a, n)) + num(st, "VALUE", c))
            }
            "data_showvariable" -> showMonitor(a, field(st, "VARIABLE"), false, true)
            "data_hidevariable" -> showMonitor(a, field(st, "VARIABLE"), false, false)
            "data_showlist" -> showMonitor(a, field(st, "LIST"), true, true)
            "data_hidelist" -> showMonitor(a, field(st, "LIST"), true, false)
            "data_addtolist" -> { list(a, field(st, "LIST")).add(value(st, "ITEM", c)); redraw = true }
            "data_deleteoflist" -> {
                val l = list(a, field(st, "LIST"))
                val i = str(st, "INDEX", c)
                if (i == "all") l.clear() else index(i, l.size)?.let { l.removeAt(it) }
                redraw = true
            }
            "data_deletealloflist" -> { list(a, field(st, "LIST")).clear(); redraw = true }
            "data_insertatlist" -> {
                val l = list(a, field(st, "LIST"))
                index(str(st, "INDEX", c), l.size + 1)?.let { l.add(it, value(st, "ITEM", c)) }
                redraw = true
            }
            "data_replaceitemoflist" -> {
                val l = list(a, field(st, "LIST"))
                index(str(st, "INDEX", c), l.size)?.let { l[it] = value(st, "ITEM", c) }
                redraw = true
            }

            // --- stylo
            "pen_clear" -> { host.penClear(); redraw = true }
            "pen_stamp" -> { host.penStamp(a); redraw = true }
            "pen_penDown" -> {
                a.pen.down = true
                host.penLine(a.x, a.y, a.x, a.y, a.pen.argb(), a.pen.size); redraw = true
            }
            "pen_penUp" -> a.pen.down = false
            "pen_setPenColorToColor" -> a.pen.setRgb(color(value(st, "COLOR", c)))
            "pen_changePenColorParamBy", "pen_setPenColorParamTo" -> {
                val p = str(st, "COLOR_PARAM", c)
                val v = num(st, "VALUE", c)
                val add = st.opcode == "pen_changePenColorParamBy"
                when (p) {
                    "color" -> a.pen.color = ((if (add) a.pen.color + v else v) % 100 + 100) % 100
                    "saturation" -> a.pen.saturation = (if (add) a.pen.saturation + v else v).coerceIn(0.0, 100.0)
                    "brightness" -> a.pen.brightness = (if (add) a.pen.brightness + v else v).coerceIn(0.0, 100.0)
                    "transparency" -> a.pen.transparency = (if (add) a.pen.transparency + v else v).coerceIn(0.0, 100.0)
                }
            }
            "pen_changePenSizeBy" -> a.pen.size = (a.pen.size + num(st, "SIZE", c)).coerceIn(1.0, 1200.0)
            "pen_setPenSizeTo" -> a.pen.size = num(st, "SIZE", c).coerceIn(1.0, 1200.0)

            // --- blocs personnalisés
            "procedures_call" -> {
                val pd = st.proc?.let { programs[a.sprite]?.procs?.get(it) } ?: return
                val args = HashMap<String, Any>()
                pd.params.forEachIndexed { i, n ->
                    val e = st.procArgs.getOrNull(i)
                    args[n] = if (e == null) (if (pd.paramKinds[i] == 'b') false else "") else eval(e, c)
                }
                val warp = c.warp || pd.warp
                if (warp && !c.warp) c.t.warpStart = host.now()
                try {
                    execList(pd.body, Ctx(c.t, args, warp, true))
                } catch (e: StopThis) {
                    // « stop [this script] » dans un bloc personnalisé : on sort seulement du bloc.
                    if (a.removed) throw e
                }
            }
            else -> {
                // Blocs sans effet ici (micro, extensions…) : ignorés sans planter le script.
            }
        }
    }

    // ------------------------------------------------------------------ valeurs

    private fun spec(st: Stmt, name: String): ArgSpec? = st.def?.args?.get(name)

    private fun value(st: Stmt, name: String, c: Ctx): Any {
        val e = st.inputs[name]
        if (e != null) return eval(e, c)
        val s = spec(st, name) ?: return ""
        return if (s.kind == "b") false else s.default
    }

    private fun num(st: Stmt, name: String, c: Ctx) = V.num(value(st, name, c))
    private fun str(st: Stmt, name: String, c: Ctx) = V.str(value(st, name, c))
    private fun bool(st: Stmt, name: String, c: Ctx) = V.bool(value(st, name, c))
    private fun field(st: Stmt, name: String) = st.fields[name] ?: spec(st, name)?.default ?: ""

    private fun callValue(call: Call, name: String, c: Ctx): Any {
        val e = call.inputs[name]
        if (e != null) return eval(e, c)
        val s = call.def.args[name] ?: return ""
        return if (s.kind == "b") false else s.default
    }

    private fun eval(e: Expr, c: Ctx): Any = when (e) {
        is Lit -> e.value
        is MenuLit -> e.value
        is ParamRef -> c.params[e.name] ?: ""
        is VarRef -> {
            val a = c.actor
            when {
                c.params.containsKey(e.name) -> c.params.getValue(e.name)
                findVarOwner(a, e.name) != null -> getVar(a, e.name)
                findListOwner(a, e.name) != null -> joinList(list(a, e.name))
                else -> ""
            }
        }
        is Call -> evalCall(e, c)
        EmptyExpr -> false
    }

    private fun evalCall(k: Call, c: Ctx): Any {
        val a = c.actor
        fun v(n: String) = callValue(k, n, c)
        fun n(n: String) = V.num(v(n))
        fun s(n: String) = V.str(v(n))
        fun b(n: String) = V.bool(v(n))
        fun f(n: String) = k.fields[n] ?: k.def.args[n]?.default ?: ""
        return when (k.def.opcode) {
            "operator_add" -> n("NUM1") + n("NUM2")
            "operator_subtract" -> n("NUM1") - n("NUM2")
            "operator_multiply" -> n("NUM1") * n("NUM2")
            "operator_divide" -> n("NUM1") / n("NUM2")
            "operator_mod" -> { val x = n("NUM1"); val m = n("NUM2"); val r = x % m; if (r != 0.0 && (r < 0) != (m < 0)) r + m else r }
            "operator_round" -> round(n("NUM")).let { if (it == 0.0) 0.0 else it }
            "operator_random" -> {
                val x = v("FROM"); val y = v("TO")
                val lo = min(V.num(x), V.num(y)); val hi = max(V.num(x), V.num(y))
                if (V.isWhole(x) && V.isWhole(y)) floor(lo + rnd.nextDouble() * (hi - lo + 1)).coerceAtMost(hi)
                else lo + rnd.nextDouble() * (hi - lo)
            }
            "operator_gt" -> V.compare(v("OPERAND1"), v("OPERAND2")) > 0
            "operator_lt" -> V.compare(v("OPERAND1"), v("OPERAND2")) < 0
            "operator_equals" -> V.equal(v("OPERAND1"), v("OPERAND2"))
            "operator_and" -> b("OPERAND1") && b("OPERAND2")
            "operator_or" -> b("OPERAND1") || b("OPERAND2")
            "operator_not" -> !b("OPERAND")
            "operator_join" -> s("STRING1") + s("STRING2")
            "operator_letter_of" -> { val t = s("STRING"); val i = n("LETTER").toInt(); if (i in 1..t.length) t[i - 1].toString() else "" }
            "operator_length" -> s("STRING").length.toDouble()
            "operator_contains" -> s("STRING1").lowercase().contains(s("STRING2").lowercase())
            "operator_mathop" -> mathop(f("OPERATOR"), n("NUM"))

            "motion_xposition" -> limit(a.x)
            "motion_yposition" -> limit(a.y)
            "motion_direction" -> a.direction
            "looks_size" -> round(a.size)
            "looks_costumenumbername" -> if (f("NUMBER_NAME") == "name") a.currentCostume?.name ?: "" else (a.costume + 1).toDouble()
            "looks_backdropnumbername" -> if (f("NUMBER_NAME") == "name") stage.currentCostume?.name ?: "" else (stage.costume + 1).toDouble()
            "sound_volume" -> a.volume

            "sensing_touchingobject" -> touching(a, s("TOUCHINGOBJECTMENU"))
            "sensing_touchingcolor", "sensing_coloristouchingcolor" -> false
            "sensing_distanceto" -> {
                val p = target(a, s("DISTANCETOMENU"))
                if (p == null) 10000.0 else hypot(p.first - a.x, p.second - a.y)
            }
            "sensing_answer" -> answer
            "sensing_keypressed" -> { val key = s("KEY_OPTION"); if (key == "any") keys.isNotEmpty() else keys.contains(key) }
            "sensing_mousedown" -> mouseDown
            "sensing_mousex" -> mouseX
            "sensing_mousey" -> mouseY
            "sensing_loudness" -> -1.0
            "sensing_timer" -> timer()
            "sensing_current" -> {
                val cal = Calendar.getInstance()
                when (f("CURRENTMENU")) {
                    "YEAR" -> cal.get(Calendar.YEAR); "MONTH" -> cal.get(Calendar.MONTH) + 1
                    "DATE" -> cal.get(Calendar.DAY_OF_MONTH); "DAYOFWEEK" -> cal.get(Calendar.DAY_OF_WEEK)
                    "HOUR" -> cal.get(Calendar.HOUR_OF_DAY); "MINUTE" -> cal.get(Calendar.MINUTE)
                    else -> cal.get(Calendar.SECOND)
                }.toDouble()
            }
            "sensing_dayssince2000" -> (System.currentTimeMillis() - 946684800000.0) / 86400000.0
            "sensing_username" -> ""
            "sensing_of" -> propertyOf(f("PROPERTY"), s("OBJECT"))

            "data_itemoflist" -> { val l = list(a, f("LIST")); index(s("INDEX"), l.size)?.let { l[it] } ?: "" }
            "data_itemnumoflist" -> { val l = list(a, f("LIST")); val x = v("ITEM"); (l.indexOfFirst { V.equal(it, x) } + 1).toDouble() }
            "data_lengthoflist" -> list(a, f("LIST")).size.toDouble()
            "data_listcontainsitem" -> { val x = v("ITEM"); list(a, f("LIST")).any { V.equal(it, x) } }
            else -> ""
        }
    }

    private fun limit(d: Double) = if (abs(d - round(d)) < 1e-9) round(d) else d

    private fun mathop(op: String, x: Double): Double = when (op) {
        "abs" -> abs(x)
        "floor" -> floor(x)
        "ceiling" -> kotlin.math.ceil(x)
        "sqrt" -> sqrt(x)
        "sin" -> round(sin(Math.toRadians(x)) * 1e10) / 1e10
        "cos" -> round(cos(Math.toRadians(x)) * 1e10) / 1e10
        "tan" -> {
            val m = ((x % 360) + 360) % 360
            when (m) { 90.0 -> Double.POSITIVE_INFINITY; 270.0 -> Double.NEGATIVE_INFINITY; else -> round(kotlin.math.tan(Math.toRadians(x)) * 1e10) / 1e10 }
        }
        "asin" -> Math.toDegrees(kotlin.math.asin(x))
        "acos" -> Math.toDegrees(kotlin.math.acos(x))
        "atan" -> Math.toDegrees(kotlin.math.atan(x))
        "ln" -> kotlin.math.ln(x)
        "log" -> kotlin.math.log10(x)
        "e ^" -> kotlin.math.exp(x)
        "10 ^" -> Math.pow(10.0, x)
        else -> 0.0
    }

    private fun propertyOf(prop: String, obj: String): Any {
        if (obj == "_stage_" || obj == "Stage") return when (prop) {
            "backdrop #" -> (stage.costume + 1).toDouble()
            "backdrop name" -> stage.currentCostume?.name ?: ""
            "volume" -> stage.volume
            else -> stage.vars[prop] ?: 0.0
        }
        val t = original(obj) ?: return 0.0
        return when (prop) {
            "x position" -> limit(t.x)
            "y position" -> limit(t.y)
            "direction" -> t.direction
            "costume #" -> (t.costume + 1).toDouble()
            "costume name" -> t.currentCostume?.name ?: ""
            "size" -> round(t.size)
            "volume" -> t.volume
            else -> t.vars[prop] ?: 0.0
        }
    }

    // ------------------------------------------------------------------ variables

    private fun findVarOwner(a: Actor, name: String): Actor? = when {
        a.vars.containsKey(name) -> a
        stage.vars.containsKey(name) -> stage
        else -> null
    }

    private fun findListOwner(a: Actor, name: String): Actor? = when {
        a.lists.containsKey(name) -> a
        stage.lists.containsKey(name) -> stage
        else -> null
    }

    fun getVar(a: Actor, name: String): Any = findVarOwner(a, name)?.vars?.get(name) ?: 0.0

    fun setVar(a: Actor, name: String, v: Any) {
        (findVarOwner(a, name) ?: stage).vars[name] = v
        if (monitors.isNotEmpty()) redraw = true
    }

    fun list(a: Actor, name: String): MutableList<Any> =
        (findListOwner(a, name) ?: stage).lists.getOrPut(name) { ArrayList() }

    private fun joinList(l: List<Any>): String {
        val parts = l.map { V.str(it) }
        return if (parts.all { it.length == 1 }) parts.joinToString("") else parts.joinToString(" ")
    }

    /** Position (1 = premier) vers un indice Kotlin, avec « last », « random » / « any ». */
    private fun index(i: String, size: Int): Int? {
        if (size <= 0) return null
        val n = when (i) {
            "last" -> size
            "random", "any" -> rnd.nextInt(1, size + 1)
            else -> V.num(i).toInt()
        }
        return if (n in 1..size) n - 1 else null
    }

    private fun showMonitor(a: Actor, name: String, isList: Boolean, show: Boolean) {
        val owner = if (isList) findListOwner(a, name) else findVarOwner(a, name)
        val key = (if (isList) "list:" else "var:") + (if (owner == null || owner.isStage) "" else owner.name + ":") + name
        if (show) monitors[key] = Monitor(if (owner == null || owner.isStage) null else owner, name, isList)
        else monitors.remove(key)
        redraw = true
    }

    fun monitorValue(m: Monitor): Any = if (m.isList) list(m.owner ?: stage, m.name) else getVar(m.owner ?: stage, m.name)

    // ------------------------------------------------------------------ mouvement et apparence

    private fun moveTo(a: Actor, nx: Double, ny: Double) {
        if (a.isStage) return
        val ox = a.x; val oy = a.y
        a.x = nx; a.y = ny
        keepInFence(a)
        if (a.pen.down) host.penLine(ox, oy, a.x, a.y, a.pen.argb(), a.pen.size)
        if (a.visible || a.pen.down) redraw = true
    }

    private fun keepInFence(a: Actor) {
        val b = a.bounds()
        val inset = floor(min(15.0, min(b.right - b.left, b.top - b.bottom) / 2))
        var dx = 0.0; var dy = 0.0
        if (b.right < -240 + inset) dx = -240 + inset - b.right
        if (b.left > 240 - inset) dx = 240 - inset - b.left
        if (b.top < -180 + inset) dy = -180 + inset - b.top
        if (b.bottom > 180 - inset) dy = 180 - inset - b.bottom
        a.x += dx; a.y += dy
    }

    private fun setDirection(a: Actor, d: Double) {
        if (a.isStage || d.isNaN() || d.isInfinite()) return
        var x = ((d + 180) % 360 + 360) % 360 - 180
        if (x == -180.0) x = 180.0
        a.direction = x
        redraw = true
    }

    private fun bounce(a: Actor) {
        val b = a.bounds()
        val dl = max(0.0, 240 + b.left); val dt = max(0.0, 180 - b.top)
        val dr = max(0.0, 240 - b.right); val db = max(0.0, 180 + b.bottom)
        val m = min(min(dl, dt), min(dr, db))
        if (m > 0) return
        val r = Math.toRadians(90 - a.direction)
        var dx = cos(r); var dy = -sin(r)
        when (m) {
            dl -> dx = max(0.2, abs(dx))
            dt -> dy = max(0.2, abs(dy))
            dr -> dx = -max(0.2, abs(dx))
            else -> dy = -max(0.2, abs(dy))
        }
        setDirection(a, Math.toDegrees(atan2(dy, dx)) + 90)
        val nb = a.bounds()
        var mx = 0.0; var my = 0.0
        if (nb.left < -240) mx = -240 - nb.left
        if (nb.right > 240) mx = 240 - nb.right
        if (nb.bottom < -180) my = -180 - nb.bottom
        if (nb.top > 180) my = 180 - nb.top
        moveTo(a, a.x + mx, a.y + my)
    }

    private suspend fun SequenceScope<Unit>.glide(c: Ctx, secs: Double, tx: Double, ty: Double) {
        val a = c.actor
        val sx = a.x; val sy = a.y
        val start = host.now()
        val dur = secs * 1000
        if (dur <= 0) { moveTo(a, tx, ty); return }
        while (true) {
            val f = (host.now() - start) / dur
            if (f >= 1) { moveTo(a, tx, ty); break }
            moveTo(a, sx + (tx - sx) * f, sy + (ty - sy) * f)
            yield(Unit)
        }
    }

    /** Position désignée par un menu : position au hasard, pointeur de souris ou nom de lutin. */
    private fun target(a: Actor, to: String): Pair<Double, Double>? = when (to) {
        "_random_", "random position" -> Pair(rnd.nextInt(-240, 241).toDouble(), rnd.nextInt(-180, 181).toDouble())
        "_mouse_", "mouse-pointer" -> Pair(mouseX, mouseY)
        else -> original(to)?.let { Pair(it.x, it.y) }
    }

    private fun touching(a: Actor, what: String): Boolean {
        if (a.isStage || !a.visible) return false
        val b = a.bounds()
        return when (what) {
            "_edge_", "edge" -> b.left < -240 || b.right > 240 || b.bottom < -180 || b.top > 180
            "_mouse_", "mouse-pointer" -> b.contains(mouseX, mouseY)
            else -> layers.any { o -> o !== a && o.name == what && o.visible && !o.removed && o.bounds().intersects(b) }
        }
    }

    private fun speak(a: Actor, text: String, think: Boolean): Int {
        a.say = text.ifEmpty { null }
        a.thinking = think
        a.sayId++
        redraw = true
        return a.sayId
    }

    private fun costumeIndex(a: Actor, v: Any): Int? {
        val list = a.sprite.costumes
        if (list.isEmpty()) return null
        if (v is Double) return ((round(v).toInt() - 1) % list.size + list.size) % list.size
        val s = V.str(v)
        val byName = list.indexOfFirst { it.name == s }
        if (byName >= 0) return byName
        if (a.isStage) when (s) {
            "next backdrop" -> return (a.costume + 1) % list.size
            "previous backdrop" -> return (a.costume - 1 + list.size) % list.size
            "random backdrop" -> return if (list.size <= 1) 0 else (a.costume + 1 + rnd.nextInt(list.size - 1)) % list.size
        } else when (s) {
            "next costume" -> return (a.costume + 1) % list.size
            "previous costume" -> return (a.costume - 1 + list.size) % list.size
        }
        val t = s.trim()
        if (t.isNotEmpty() && t.toDoubleOrNull() != null) return costumeIndex(a, V.num(t))
        return null
    }

    private fun setCostume(a: Actor, v: Any) {
        costumeIndex(a, v)?.let { a.costume = it; redraw = true }
    }

    private fun switchBackdrop(v: Any): List<VmThread> {
        val i = costumeIndex(stage, v) ?: return emptyList()
        stage.costume = i
        redraw = true
        val name = stage.currentCostume?.name ?: return emptyList()
        val out = ArrayList<VmThread>()
        for (x in actors.toList()) out += startHats(x) {
            it.opcode == "event_whenbackdropswitchesto" && it.fields["BACKDROP"] == name
        }
        return out
    }

    private fun setSize(a: Actor, s: Double) {
        if (a.isStage) return
        val c = a.currentCostume
        val wh = if (c != null) Images.size(c) else doubleArrayOf(100.0, 100.0)
        val minScale = min(1.0, max(5.0 / max(wh[0], 1.0), 5.0 / max(wh[1], 1.0)))
        val maxScale = min(1.5 * 480 / max(wh[0], 1.0), 1.5 * 360 / max(wh[1], 1.0))
        a.size = s.coerceIn(minScale * 100, max(minScale, maxScale) * 100)
        keepInFence(a)
        redraw = true
    }

    private fun clampEffect(e: String, v: Double) = when (e) {
        "GHOST" -> v.coerceIn(0.0, 100.0)
        "BRIGHTNESS" -> v.coerceIn(-100.0, 100.0)
        else -> v
    }

    private fun clampSound(e: String, v: Double) = when (e) {
        "PITCH" -> v.coerceIn(-360.0, 360.0)
        "PAN" -> v.coerceIn(-100.0, 100.0)
        else -> v
    }

    private fun findSound(a: Actor, v: Any): Sound? {
        val list = a.sprite.sounds
        if (list.isEmpty()) return null
        val s = V.str(v)
        list.firstOrNull { it.name == s }?.let { return it }
        val t = s.trim()
        if (t.isNotEmpty() && t.toDoubleOrNull() != null) {
            val i = round(V.num(t)).toInt() - 1
            return list[(i % list.size + list.size) % list.size]
        }
        return null
    }

    private fun startSound(a: Actor, s: Sound): Playing? {
        val p = host.playSound(a, s) ?: return null
        playing.getOrPut(a) { ArrayList() }.apply { removeAll { it.done }; add(p) }
        return p
    }

    // ------------------------------------------------------------------ clones

    private fun makeClone(src: Actor) {
        if (cloneCount >= 300) return
        val c = src.cloneOf()
        val i = layers.indexOf(src)
        layers.add(if (i < 0) layers.size else i, c)
        cloneCount++
        redraw = true
        startHats(c) { it.opcode == "control_start_as_clone" }
    }

    private fun removeClone(a: Actor) {
        a.removed = true
        layers.remove(a)
        cloneCount--
        threads.forEach { if (it.actor === a) it.done = true }
        playing.remove(a)?.forEach { it.stop() }
        redraw = true
    }

    // ------------------------------------------------------------------ couleurs

    /** Couleur Scratch (« #ff8800 » ou nombre décimal) vers ARGB. */
    fun color(v: Any): Int {
        val s = V.str(v).trim()
        if (s.startsWith("#")) {
            var h = s.substring(1)
            if (h.length == 3) h = h.map { "$it$it" }.joinToString("")
            val n = h.toLongOrNull(16) ?: return 0xFF000000.toInt()
            return if (h.length == 8) n.toInt() else (0xFF000000 or n).toInt()
        }
        val n = V.num(v).toLong()
        return if ((n ushr 24) == 0L) (0xFF000000 or n).toInt() else n.toInt()
    }

    // ------------------------------------------------------------------ enregistrement

    /** Recopie l'état des lutins (position, costume, variables…) dans le projet, pour l'enregistrer. */
    fun saveState() {
        for (a in actors) {
            if (a.isClone) continue
            val s = a.sprite
            s.x = a.x; s.y = a.y; s.direction = a.direction; s.size = a.size; s.visible = a.visible
            s.costume = a.costume; s.rotationStyle = a.rotationStyle; s.draggable = a.draggable; s.volume = a.volume
            s.variables.clear(); s.variables.putAll(a.vars)
            s.lists.clear(); for ((k, l) in a.lists) s.lists[k] = ArrayList(l)
        }
        layers.filter { !it.isClone }.forEachIndexed { i, a -> a.sprite.layer = i + 1 }
    }
}
