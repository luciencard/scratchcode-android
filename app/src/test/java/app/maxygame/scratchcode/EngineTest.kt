package app.maxygame.scratchcode

import app.maxygame.scratchcode.engine.Host
import app.maxygame.scratchcode.engine.Runtime
import app.maxygame.scratchcode.engine.V
import app.maxygame.scratchcode.io.Sb3
import app.maxygame.scratchcode.lang.Decompiler
import app.maxygame.scratchcode.lang.Parser
import app.maxygame.scratchcode.lang.Stmt
import app.maxygame.scratchcode.lang.Table
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class EngineTest {
    private val table = Table(File("src/main/assets/blocks.json").readText())

    /** Horloge de test : avance de 5 ms à chaque lecture, pour que les attentes finissent. */
    private class TestHost : Host {
        var t = 0L
        override fun now(): Long { t += 5; return t }
    }

    private fun run(code: String, frames: Int = 200, stageCode: String = ""): Runtime {
        val p = Sb3.newProject("test")
        p.sprites[0].code = code
        p.stage.code = stageCode
        val rt = Runtime(p, table, TestHost())
        assertTrue(rt.errors.toString(), rt.errors.isEmpty())
        rt.greenFlag()
        repeat(frames) { rt.tick() }
        return rt
    }

    @Test fun boucleEtMouvement() {
        val rt = run("when flag clicked\ngo to x: (0) y: (0)\nrepeat (10)\n    change x by (5)\nend")
        assertEquals(50.0, rt.layers[0].x, 0.001)
    }

    @Test fun variablesEtMessages() {
        val rt = run(
            "when flag clicked\nset [score v] to (0)\nbroadcast [plus v]\n\nwhen I receive [plus v]\nchange [score v] by (3)\nchange [score v] by ((2) * (4))",
        )
        assertEquals(11.0, V.num(rt.getVar(rt.layers[0], "score")), 0.0)
    }

    @Test fun conditionsListesEtBlocsPerso() {
        val rt = run(
            """
            define ajouter (n) fois
            repeat (n)
                add [x] to [items v]
            end

            when flag clicked
            delete all of [items v]
            ajouter (4) fois
            if <(length of [items v]) = (4)> then
                set [ok v] to [oui]
            else
                set [ok v] to [non]
            end
            """.trimIndent(),
        )
        assertEquals("oui", V.str(rt.getVar(rt.layers[0], "ok")))
    }

    @Test fun clones() {
        val rt = run("when flag clicked\nhide\nrepeat (3)\n    create clone of (myself v)\nend\n\nwhen I start as a clone\nshow")
        assertEquals(3, rt.cloneCount)
    }

    @Test fun rebondSurLeBord() {
        val rt = run("when flag clicked\ngo to x: (0) y: (0)\npoint in direction (90)\nrepeat (30)\n    move (10) steps\n    if on edge, bounce\nend")
        assertTrue(rt.layers[0].direction < 0)
        assertTrue(rt.layers[0].x in -240.0..240.0)
    }

    @Test fun enregistrerPuisRelireUnSb3() {
        val code = """
            when flag clicked
            set [score v] to (0)
            forever
                if <key (space v) pressed?> then
                    change [score v] by (1)
                    say (join [Score : ] (score)) for (1) seconds
                end
                if <touching (edge v)?> then
                    turn right (180) degrees
                end
                move (pick random (1) to (5)) steps
            """.trimIndent()
        val p = Sb3.newProject("aller-retour")
        p.sprites[0].code = code
        p.sprites[0].codeEdited = true
        val bytes = Sb3.save(p, table)
        val back = Sb3.load(bytes, table, "aller-retour")
        val again = back.sprites[0].code
        // Le code relu doit donner exactement les mêmes blocs.
        fun shape(l: List<Stmt>): String = l.joinToString(",") { it.opcode + "{" + shape(it.body) + "|" + shape(it.body2) + "}" + it.inputs.keys.sorted() + it.fields }
        val a = Parser(table).parse(code)
        val b = Parser(table).parse(again)
        assertTrue(b.errors.toString(), b.errors.isEmpty())
        assertEquals(shape(a.scripts[0].body), shape(b.scripts[0].body))
        assertEquals(1, back.sprites[0].costumes.size)
        assertTrue(back.stage.variables.containsKey("score"))
    }

    @Test fun blocsPersoAllerRetour() {
        val p = Sb3.newProject("perso")
        p.sprites[0].code = "define! carré (taille) <plein>\nrepeat (4)\n    move (taille) steps\n    turn right (90) degrees\nend\n\nwhen flag clicked\npen down\ncarré (50) <(1) = (1)>"
        p.sprites[0].codeEdited = true
        val back = Sb3.load(Sb3.save(p, table), table, "perso")
        val prog = Parser(table).parse(back.sprites[0].code)
        assertTrue(back.sprites[0].code + prog.errors, prog.errors.isEmpty())
        val def = prog.procs.values.single()
        assertTrue(def.warp)
        assertEquals("carré %s %b", def.proccode)
        val proj = JSONObject(String(java.util.zip.ZipInputStream(Sb3.save(p, table).inputStream()).let { it.nextEntry; it.readBytes() }))
        assertTrue(proj.getJSONArray("extensions").toString().contains("pen"))
        assertTrue(Decompiler(table, proj.getJSONArray("targets").getJSONObject(1).getJSONObject("blocks")).run().contains("pen down"))
    }
}
