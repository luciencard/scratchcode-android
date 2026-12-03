package app.maxygame.scratchcode

import app.maxygame.scratchcode.lang.Call
import app.maxygame.scratchcode.lang.Lit
import app.maxygame.scratchcode.lang.MenuLit
import app.maxygame.scratchcode.lang.Parser
import app.maxygame.scratchcode.lang.ParamRef
import app.maxygame.scratchcode.lang.Table
import app.maxygame.scratchcode.lang.VarRef
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ParserTest {
    private val table = Table(File("src/main/assets/blocks.json").readText())
    private fun parse(code: String) = Parser(table).parse(code)

    @Test fun chatQuiRebondit() {
        val p = parse(
            """
            when flag clicked
            forever
                move (10) steps
                if on edge, bounce
            """.trimIndent()
        )
        assertTrue(p.errors.toString(), p.errors.isEmpty())
        val s = p.scripts.single()
        assertEquals("event_whenflagclicked", s.hat!!.opcode)
        val forever = s.body.single()
        assertEquals("control_forever", forever.opcode)
        assertEquals(listOf("motion_movesteps", "motion_ifonedgebounce"), forever.body.map { it.opcode })
        assertEquals(Lit("10"), forever.body[0].inputs["STEPS"])
    }

    @Test fun conditionsEtOperateurs() {
        val p = parse(
            """
            when [space v] key pressed
            if <<(x position) > (200)> and <not <touching (edge v)?>>> then
                set [score v] to ((score) + (1))
            else
                say [Perdu !] for (2) seconds
            end
            """.trimIndent()
        )
        assertTrue(p.errors.toString(), p.errors.isEmpty())
        val s = p.scripts.single()
        assertEquals("space", s.hat!!.fields["KEY_OPTION"])
        val iff = s.body.single()
        assertEquals("control_if", iff.opcode)
        assertEquals(1, iff.body.size)
        assertEquals(1, iff.body2.size)
        val and = iff.inputs["CONDITION"] as Call
        assertEquals("operator_and", and.def.opcode)
        val not = and.inputs["OPERAND2"] as Call
        val touching = not.inputs["OPERAND"] as Call
        assertEquals("sensing_touchingobject", touching.def.opcode)
        assertEquals(MenuLit("_edge_"), touching.inputs["TOUCHINGOBJECTMENU"])
        val set = iff.body[0]
        assertEquals("score", set.fields["VARIABLE"])
        val add = set.inputs["VALUE"] as Call
        assertEquals("operator_add", add.def.opcode)
        assertEquals(VarRef("score"), add.inputs["NUM1"])
    }

    @Test fun blocsPersonnalises() {
        val p = parse(
            """
            define sauter (hauteur)
            change y by (hauteur)

            when flag clicked
            sauter (10)
            """.trimIndent()
        )
        assertTrue(p.errors.toString(), p.errors.isEmpty())
        val def = p.procs.values.single()
        assertEquals("sauter %s", def.proccode)
        assertEquals(ParamRef("hauteur"), def.body.single().inputs["DY"])
        val call = p.scripts.last().body.single()
        assertEquals("procedures_call", call.opcode)
        assertEquals(listOf(Lit("10")), call.procArgs)
    }

    @Test fun listesEtTextes() {
        val p = parse(
            """
            when flag clicked
            add [pomme] to [fruits v]
            say (item (1) of [fruits v])
            say (length of [fruits v])
            say (length of [bonjour])
            """.trimIndent()
        )
        assertTrue(p.errors.toString(), p.errors.isEmpty())
        val b = p.scripts.single().body
        assertEquals("fruits", b[0].fields["LIST"])
        assertEquals("data_itemoflist", (b[1].inputs["MESSAGE"] as Call).def.opcode)
        assertEquals("data_lengthoflist", (b[2].inputs["MESSAGE"] as Call).def.opcode)
        assertEquals("operator_length", (b[3].inputs["MESSAGE"] as Call).def.opcode)
    }

    @Test fun erreursAvecNumeroDeLigne() {
        val p = parse("when flag clicked\nvoler très haut\nmove (5) steps")
        assertEquals(1, p.errors.size)
        assertEquals(2, p.errors[0].line)
        assertEquals(1, p.scripts.single().body.size)
    }

    @Test fun tousLesModelesSontReconnus() {
        // Chaque bloc de la table doit pouvoir être relu à partir de son propre texte.
        for (def in table.defs) for (tpl in def.templates) {
            val key = app.maxygame.scratchcode.lang.Lexer.tokenize(tpl.raw).key
            assertTrue("${def.opcode} : « ${tpl.raw} »", table.find(key).any { it.first === def })
        }
    }
}
