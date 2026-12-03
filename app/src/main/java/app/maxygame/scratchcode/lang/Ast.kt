package app.maxygame.scratchcode.lang

/** Une valeur dans le code : nombre ou texte, menu, variable, paramètre de bloc personnalisé, ou bloc imbriqué. */
sealed interface Expr

data class Lit(val value: String) : Expr
data class MenuLit(val value: String) : Expr
data class VarRef(val name: String) : Expr
data class ParamRef(val name: String) : Expr
data class Call(val def: BlockDef, val inputs: Map<String, Expr>, val fields: Map<String, String>) : Expr
object EmptyExpr : Expr

/** Une instruction (une ligne de code). Les blocs C (forever, if…) ont un ou deux corps. */
class Stmt(
    val opcode: String,
    val def: BlockDef?,
    val inputs: Map<String, Expr>,
    val fields: Map<String, String>,
    val line: Int,
) {
    var body: List<Stmt> = emptyList()
    var body2: List<Stmt> = emptyList()
    /** procedures_call : clé du bloc personnalisé appelé, et ses valeurs. */
    var proc: String? = null
    var procArgs: List<Expr> = emptyList()
}

/** Un bloc personnalisé : « define sauter (hauteur) » (ou « define! » pour l'exécuter sans rafraîchir l'écran). */
class ProcDef(
    val key: String,
    val label: String,
    val params: List<String>,
    val paramKinds: List<Char>,
    val warp: Boolean,
    val line: Int,
) {
    var body: List<Stmt> = emptyList()
    /** Le texte Scratch du bloc : « sauter %s ». */
    val proccode: String
        get() = Regex("""\([^()]*\)|<[^<>]*>""").replace(label) { m -> if (m.value.startsWith("<")) "%b" else "%s" }
}

class Script(val hat: Stmt?, val body: List<Stmt>, val proc: ProcDef?)

data class CodeError(val line: Int, val message: String)

class Program(val scripts: List<Script>, val procs: Map<String, ProcDef>, val errors: List<CodeError>) {
    companion object { val EMPTY = Program(emptyList(), emptyMap(), emptyList()) }
}
