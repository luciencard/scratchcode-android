package app.maxygame.scratchcode.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextDecoration
import app.maxygame.scratchcode.engine.ProjectModel
import app.maxygame.scratchcode.engine.SpriteModel
import app.maxygame.scratchcode.lang.BlockDef
import app.maxygame.scratchcode.lang.Lexer
import app.maxygame.scratchcode.lang.Shape
import app.maxygame.scratchcode.lang.Table
import app.maxygame.scratchcode.lang.Template

/** Les catégories de blocs, avec leur couleur (assombrie pour rester lisible sur fond clair). */
enum class Category(val key: String, val label: String, val color: Color) {
    EVENT("event", "Événements", Color(0xFFC88A00)),
    MOTION("motion", "Mouvement", Color(0xFF3B7FE0)),
    LOOKS("looks", "Apparence", Color(0xFF7F4FE8)),
    SOUND("sound", "Son", Color(0xFFB34DB3)),
    CONTROL("control", "Contrôle", Color(0xFFC17A0B)),
    SENSING("sensing", "Capteurs", Color(0xFF1C8CC4)),
    OPERATOR("operator", "Opérateurs", Color(0xFF2F9A3A)),
    DATA("data", "Variables", Color(0xFFDC6E00)),
    LIST("list", "Listes", Color(0xFFD9531A)),
    PEN("pen", "Stylo", Color(0xFF0C9C75)),
    CUSTOM("custom", "Mes blocs", Color(0xFFD9475F));

    companion object {
        fun of(key: String) = entries.firstOrNull { it.key == key } ?: CONTROL
    }
}

/** Colore chaque ligne du code selon la catégorie de son bloc ; souligne en rouge les lignes en erreur. */
class CodeColors(private val table: Table, private val errorLines: Set<Int>, private val procs: Set<String>) : VisualTransformation {
    private val comment = SpanStyle(color = Color(0xFF8A8FA3), fontStyle = FontStyle.Italic)
    private val error = SpanStyle(color = Color(0xFFD93025), textDecoration = TextDecoration.Underline)
    private val inner = SpanStyle(color = Color(0xFF3D4257), fontWeight = FontWeight.Normal)

    override fun filter(text: AnnotatedString): TransformedText {
        val src = text.text
        val out = buildAnnotatedString {
            append(src)
            var start = 0
            src.split("\n").forEachIndexed { i, line ->
                val end = start + line.length
                val t = line.trim()
                when {
                    t.isEmpty() -> {}
                    t.startsWith("//") -> addStyle(comment, start, end)
                    errorLines.contains(i + 1) -> addStyle(error, start, end)
                    else -> {
                        addStyle(SpanStyle(color = colorOf(t), fontWeight = FontWeight.SemiBold), start, end)
                        // Les valeurs entre ( ) et [ ] restent en couleur neutre.
                        var depth = 0
                        var from = -1
                        line.forEachIndexed { j, c ->
                            if (c == '(' || c == '[') { if (depth == 0) from = j + 1; depth++ }
                            else if ((c == ')' || c == ']') && depth > 0) {
                                depth--
                                if (depth == 0 && from >= 0) {
                                    val inside = line.substring(from, j)
                                    if (Lexer.tokenize(inside).groups.isEmpty() && table.find(Lexer.tokenize(inside).key).isEmpty())
                                        addStyle(inner, start + from, start + j)
                                }
                            }
                        }
                    }
                }
                start = end + 1
            }
        }
        return TransformedText(out, OffsetMapping.Identity)
    }

    private fun colorOf(t: String): Color {
        if (t == "else" || t == "end") return Category.CONTROL.color
        if (t.startsWith("define")) return Category.CUSTOM.color
        val key = Lexer.tokenize(t).key
        val def = table.find(key).firstOrNull()?.first ?: return if (procs.contains(key)) Category.CUSTOM.color else Color(0xFF3D4257)
        return Category.of(def.category).color
    }
}

/** Une ligne de code prête à insérer, avec les valeurs par défaut du bloc (pour la palette). */
object Snippets {
    fun forCategory(table: Table, cat: Category, project: ProjectModel, sprite: SpriteModel): List<Pair<String, BlockDef?>> {
        if (cat == Category.CUSTOM) {
            val list = ArrayList<Pair<String, BlockDef?>>()
            list += "define mon bloc (valeur)" to null
            list += "define! mon bloc rapide" to null
            return list
        }
        return table.defs.filter { !it.hidden && Category.of(it.category) == cat && it.shape != Shape.C2 }
            .filter { sprite.isStage.not() || it.category != "motion" }
            .map { fill(table, it, project, sprite) to it }
    }

    fun fill(table: Table, def: BlockDef, project: ProjectModel, sprite: SpriteModel): String {
        val sb = StringBuilder()
        for (p in def.templates[0].parts) {
            if (sb.isNotEmpty()) sb.append(' ')
            when (p) {
                is Template.Word -> sb.append(p.text)
                is Template.Slot -> {
                    val spec = def.args[p.name]
                    val kind = spec?.kind ?: "s"
                    val dflt = spec?.default ?: ""
                    val otherSprite = project.sprites.firstOrNull { it !== sprite }?.name ?: sprite.name
                    sb.append(when (kind) {
                        "f" -> "[${table.menuLabel(spec?.menu, dflt).ifEmpty { firstOf(table, spec?.menu, project, sprite) }} v]"
                        "m" -> {
                            val label = if (dflt.isNotEmpty()) table.menuLabel(spec?.menu, dflt) else firstOf(table, spec?.menu, project, sprite)
                            "(${label.ifEmpty { otherSprite }} v)"
                        }
                        "var" -> "[${(sprite.variables.keys + project.stage.variables.keys).firstOrNull() ?: "score"} v]"
                        "list" -> "[${(sprite.lists.keys + project.stage.lists.keys).firstOrNull() ?: "liste"} v]"
                        "bcf" -> "[${project.broadcastIds.keys.firstOrNull() ?: "message1"} v]"
                        "bc" -> "(${project.broadcastIds.keys.firstOrNull() ?: "message1"} v)"
                        "b" -> "<>"
                        "col" -> "(#ff6680)"
                        "s" -> "[$dflt]"
                        else -> "($dflt)"
                    })
                }
            }
        }
        val t = sb.toString()
        return if (def.shape == Shape.BOOLEAN) "<$t>" else if (def.shape == Shape.REPORTER) "($t)" else t
    }

    private fun firstOf(table: Table, menu: String?, project: ProjectModel, sprite: SpriteModel): String {
        val items = table.menus[menu ?: return ""] ?: return ""
        for ((label, _) in items) when (label) {
            "@costumes" -> sprite.costumes.firstOrNull()?.let { return it.name }
            "@backdrops" -> project.stage.costumes.firstOrNull()?.let { return it.name }
            "@sounds" -> sprite.sounds.firstOrNull()?.let { return it.name }
            "@sprites" -> project.sprites.firstOrNull { it !== sprite }?.let { return it.name }
            else -> return label
        }
        return ""
    }
}
