package app.maxygame.scratchcode.lang

/** Une entrée entre parenthèses, crochets ou chevrons, avec son contenu. */
data class Group(val open: Char, val inner: String)

/** Une ligne découpée : sa clé (texte sans les entrées) et ses entrées dans l'ordre. */
class Tokens(val key: String, val groups: List<Group>)

object Lexer {
    /** Un < ou > entouré d'espaces est l'opérateur « plus petit / plus grand », pas un chevron. */
    fun isOperatorAngle(s: String, i: Int): Boolean =
        i > 0 && i < s.length - 1 && s[i - 1].isWhitespace() && s[i + 1].isWhitespace()

    /** Position du caractère qui ferme l'entrée ouverte en `start`, ou -1. */
    fun closeIndex(s: String, start: Int): Int {
        val stack = ArrayList<Char>()
        var i = start
        while (i < s.length) {
            val c = s[i]
            val top = stack.lastOrNull()
            if (top == ']') {
                // Dans un texte entre crochets, seuls les crochets comptent.
                if (c == '[') stack += ']' else if (c == ']') stack.removeAt(stack.size - 1)
            } else when (c) {
                '(' -> stack += ')'
                '[' -> stack += ']'
                '<' -> if (!isOperatorAngle(s, i)) stack += '>'
                ')' -> if (top == ')') stack.removeAt(stack.size - 1)
                '>' -> if (top == '>' && !isOperatorAngle(s, i)) stack.removeAt(stack.size - 1)
            }
            if (stack.isEmpty()) return i
            i++
        }
        return -1
    }

    fun tokenize(s: String): Tokens {
        val key = StringBuilder()
        val groups = ArrayList<Group>()
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '(' || c == '[' || (c == '<' && !isOperatorAngle(s, i))) {
                val j = closeIndex(s, i)
                if (j > i) {
                    groups += Group(c, s.substring(i + 1, j))
                    key.append('§')
                    i = j + 1
                    continue
                }
            }
            if (!c.isWhitespace()) key.append(c.lowercaseChar())
            i++
        }
        return Tokens(key.toString(), groups)
    }
}

/**
 * Lit le code ScratchCode (une ligne par bloc, syntaxe « scratchblocks » en anglais) et en fait un programme.
 * Règles : une ligne vide entre deux scripts, l'intérieur d'un bloc C indenté (4 espaces), « else » et « end »
 * au niveau du bloc C, « // » pour les commentaires, « define » / « define! » pour les blocs personnalisés.
 */
class Parser(private val table: Table) {
    private data class Line(val indent: Int, val text: String, val no: Int)

    private val errors = ArrayList<CodeError>()
    private val procs = LinkedHashMap<String, ProcDef>()
    private var params: Set<String> = emptySet()
    private var cur: List<Line> = emptyList()
    private var pos = 0

    fun parse(code: String): Program {
        errors.clear(); procs.clear()
        val lines = code.replace("\t", "    ").replace("\r", "").split("\n").mapIndexed { n, raw ->
            val t = if (raw.trimStart().startsWith("//")) "" else raw.trimEnd()
            Line(t.length - t.trimStart().length, t.trim(), n + 1)
        }
        // Les blocs personnalisés d'abord, pour reconnaître leurs appels partout dans le code.
        for (l in lines) if (isDefine(l.text)) parseDefine(l)?.let { procs[it.key] = it }

        // Découpage en scripts : une ligne vide suivie d'une ligne non indentée commence un nouveau script.
        val chunks = ArrayList<List<Line>>()
        var current = ArrayList<Line>()
        var blank = false
        for (l in lines) {
            if (l.text.isEmpty()) { blank = true; continue }
            if (blank && l.indent == 0 && current.isNotEmpty()) { chunks += current; current = ArrayList() }
            blank = false
            current += l
        }
        if (current.isNotEmpty()) chunks += current

        val scripts = ArrayList<Script>()
        for (c in chunks) parseChunk(c)?.let { scripts += it }
        return Program(scripts, LinkedHashMap(procs), ArrayList(errors))
    }

    private fun isDefine(t: String) = t == "define" || t.startsWith("define ") || t.startsWith("define!")

    private fun parseDefine(l: Line): ProcDef? {
        val warp = l.text.startsWith("define!")
        val rest = l.text.removePrefix(if (warp) "define!" else "define").trim()
        if (rest.isEmpty()) { errors += CodeError(l.no, "Il manque le nom du bloc après « define »."); return null }
        val tk = Lexer.tokenize(rest)
        val names = tk.groups.map { it.inner.trim() }
        val kinds = tk.groups.map { if (it.open == '<') 'b' else 's' }
        return ProcDef(tk.key, rest, names, kinds, warp, l.no)
    }

    private fun parseChunk(c: List<Line>): Script? {
        cur = c; pos = 0
        val first = c[0]
        if (isDefine(first.text)) {
            val key = parseDefine(first)?.key ?: return null
            val pd = procs[key] ?: return null
            params = pd.params.toSet()
            pos = 1
            pd.body = parseSeq(first.indent)
            params = emptySet()
            return Script(null, pd.body, pd)
        }
        val hat = parseHat(first)
        if (hat != null) {
            pos = 1
            return Script(hat, parseSeq(first.indent), null)
        }
        // Script sans chapeau : gardé (comme dans Scratch) mais il ne se lance jamais tout seul.
        return Script(null, parseSeq(first.indent), null)
    }

    private fun parseSeq(minIndent: Int): List<Stmt> {
        val out = ArrayList<Stmt>()
        while (pos < cur.size) {
            val l = cur[pos]
            if (l.indent < minIndent) break
            if (l.text == "end" || l.text == "else") {
                if (minIndent == 0 && cur[0].indent == 0 && out.isEmpty().not()) { pos++; continue }
                break
            }
            pos++
            val st = parseStmt(l.text, l.no) ?: continue
            out += st
            if (st.def?.isC == true) {
                st.body = parseSeq(l.indent + 1)
                if (pos < cur.size && cur[pos].text == "else") {
                    pos++
                    st.body2 = parseSeq(l.indent + 1)
                }
                if (pos < cur.size && cur[pos].text == "end") pos++
            }
        }
        return out
    }

    // ------------------------------------------------------------------ lignes

    private fun parseHat(l: Line): Stmt? {
        val tk = Lexer.tokenize(l.text)
        val c = best(table.find(tk.key).filter { it.first.shape == Shape.HAT }, tk) ?: return null
        return build(c.first, c.second, tk, l.no)
    }

    private fun parseStmt(text: String, no: Int): Stmt? {
        val tk = Lexer.tokenize(text)
        val cands = table.find(tk.key).filter { it.first.shape != Shape.HAT && !it.first.isExpression }
        val c = best(cands, tk)
        if (c != null) {
            var def = c.first
            // « if … then » suivi d'un « else » : bloc si/sinon (décidé par l'appelant via body2) — on garde control_if ici.
            if (def.opcode == "control_if_else") def = table.op("control_if") ?: def
            val st = build(def, c.second, tk, no)
            return st
        }
        procs[tk.key]?.let { pd ->
            val st = Stmt("procedures_call", null, emptyMap(), emptyMap(), no)
            st.proc = pd.key
            st.procArgs = tk.groups.map { expr(it, no) }
            return st
        }
        if (table.find(tk.key).any { it.first.shape == Shape.HAT }) {
            errors += CodeError(no, "« $text » commence un script : laisse une ligne vide avant.")
        } else {
            errors += CodeError(no, "Code inconnu : $text")
        }
        return null
    }

    /** Choisit le bon bloc quand plusieurs ont le même texte (ex. « length of [liste] » et « length of (texte) »). */
    private fun best(cands: List<Pair<BlockDef, Template>>, tk: Tokens): Pair<BlockDef, Template>? {
        if (cands.isEmpty()) return null
        if (cands.size == 1) return cands[0]
        return cands.maxByOrNull { (def, tpl) ->
            var score = if (def.hidden) -1 else 0
            tpl.slots.forEachIndexed { i, slot ->
                val g = tk.groups.getOrNull(i) ?: return@forEachIndexed
                if (g.open == slot.bracket) score += 2
                val spec = def.args[slot.name]
                // « [fruits v] » désigne une liste ou une variable ; « [bonjour] » est un texte.
                if (spec != null && (spec.kind == "list" || spec.kind == "var")) {
                    score += if (g.inner.trim().endsWith(" v")) 3 else -3
                }
                if (spec != null && spec.kind == "f") {
                    when (table.menuHas(spec.menu, g.inner.trim().removeSuffix(" v").trim())) {
                        true -> score += 3
                        false -> score -= 3
                        null -> {}
                    }
                }
            }
            score
        }
    }

    private fun build(def: BlockDef, tpl: Template, tk: Tokens, no: Int): Stmt {
        val (inputs, fields) = bind(def, tpl, tk.groups, no)
        return Stmt(def.opcode, def, inputs, fields, no)
    }

    private fun bind(def: BlockDef, tpl: Template, groups: List<Group>, no: Int): Pair<Map<String, Expr>, Map<String, String>> {
        val inputs = LinkedHashMap<String, Expr>()
        val fields = LinkedHashMap<String, String>()
        tpl.slots.forEachIndexed { i, slot ->
            val g = groups.getOrNull(i) ?: return@forEachIndexed
            val spec = def.args[slot.name]
            when {
                spec == null -> inputs[slot.name] = expr(g, no)
                spec.isField -> {
                    val label = g.inner.trim().removeSuffix(" v").trim()
                    fields[slot.name] = if (spec.kind == "f") table.menuValue(spec.menu, label) else label
                }
                spec.kind == "m" || spec.kind == "bc" -> {
                    val e = expr(g, no)
                    inputs[slot.name] = when {
                        e is MenuLit -> MenuLit(table.menuValue(spec.menu, e.value))
                        e is Lit && (g.open == '[' || spec.kind == "bc") -> MenuLit(table.menuValue(spec.menu, e.value))
                        e is VarRef && spec.kind == "m" && table.menuHas(spec.menu, e.name) == true -> MenuLit(table.menuValue(spec.menu, e.name))
                        else -> e
                    }
                }
                else -> inputs[slot.name] = expr(g, no)
            }
        }
        return inputs to fields
    }

    private val number = Regex("""^-?(\d+\.?\d*|\.\d+)([eE][-+]?\d+)?$""")

    private fun expr(g: Group, no: Int): Expr {
        val t = g.inner.trim()
        return when (g.open) {
            '<' -> if (t.isEmpty()) EmptyExpr else reporter(t, no)
            '[' -> if (t.endsWith(" v")) MenuLit(t.dropLast(2).trim()) else Lit(g.inner)
            else -> when {
                t.isEmpty() -> Lit("")
                number.matches(t) -> Lit(t)
                t.startsWith("#") && t.length in 4..9 && !t.contains(' ') -> Lit(t)
                t.endsWith(" v") -> MenuLit(t.dropLast(2).trim())
                else -> reporter(t, no)
            }
        }
    }

    private fun reporter(t: String, no: Int): Expr {
        val tk = Lexer.tokenize(t)
        val cands = table.find(tk.key).filter { it.first.isExpression }
        best(cands, tk)?.let { (def, tpl) ->
            val (inputs, fields) = bind(def, tpl, tk.groups, no)
            return Call(def, inputs, fields)
        }
        if (tk.groups.isEmpty()) return if (t in params) ParamRef(t) else VarRef(t)
        errors += CodeError(no, "Bloc inconnu : ($t)")
        return Lit("")
    }
}
