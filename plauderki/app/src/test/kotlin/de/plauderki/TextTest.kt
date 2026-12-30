package de.plauderki

import de.plauderki.gespraech.OhneDenken
import de.plauderki.gespraech.Satzschneider
import de.plauderki.gespraech.Zeile
import de.plauderki.gespraech.fuerStimme
import de.plauderki.gespraech.kuerzeAb
import de.plauderki.gespraech.nachrichten
import de.plauderki.gespraech.rollenwunsch
import de.plauderki.laden.Modelle
import de.plauderki.ton.Redepause
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TextTest {
    private fun saetze(text: String): List<String> = Satzschneider().let { s -> text.map { it.toString() }.flatMap(s::nimm) + s.rest() }

    @Test fun `cuts sentences and leaves dates and short forms whole`() {
        assertEquals(listOf("Na klar, Max!", "Am 3. Mai kommt Dr. Müller.", "Und du?"), saetze("Na klar, Max! Am 3. Mai kommt Dr. Müller. Und du?"))
    }

    @Test fun `does not speak stage directions, emojis or formatting`() {
        assertEquals("Hallo du wichtig", fuerStimme("*lächelt* Hallo 😉 du **wichtig**"))
        assertEquals(emptyList<String>(), saetze("😉 *zwinkert*"))
    }

    @Test fun `hides thinking even when the marks arrive in pieces`() {
        val f = OhneDenken()
        val aus = "<think>geheim</think>Hallo <3 du".map { it.toString() }.joinToString("") { f.nimm(it) } + f.rest()
        assertEquals("Hallo <3 du", aus)
    }

    @Test fun `recognizes when a role is asked for`() {
        assertEquals("meine strenge Chefin", rollenwunsch("Du bist jetzt meine strenge Chefin."))
        assertEquals("eine Piratin", rollenwunsch("Spiel bitte eine Piratin"))
        assertNull(rollenwunsch("Du bist lustig."))
        assertNull(rollenwunsch("Was spielst du gern?"))
    }

    @Test fun `messages take turns and begin with the user`() {
        val a = JSONArray(nachrichten("A", listOf(Zeile(false, "x"), Zeile(true, "a"), Zeile(true, "b"), Zeile(false, "c"))))
        assertEquals(listOf("system", "user", "assistant"), List(a.length()) { a.getJSONObject(it).getString("rolle") })
        assertEquals("a\nb", a.getJSONObject(1).getString("text"))
    }

    @Test fun `shortens to a line of the user`() {
        val z = List(10) { Zeile(it % 2 == 0, "1234567890") }
        assertEquals(6, kuerzeAb(z, 0, 45))
        assertEquals(0, kuerzeAb(z, 0, 1000))
    }

    @Test fun `ends after a pause and gives up in silence`() {
        val p = Redepause()
        repeat(20) { p.nimm(true) }
        repeat(30) { p.nimm(false) }
        assertFalse(p.fertig)
        repeat(6) { p.nimm(false) }
        assertTrue(p.fertig && p.gesprochen)
        val still = Redepause()
        repeat(251) { still.nimm(false) }
        assertTrue(still.fertig && !still.gesprochen)
    }

    @Test fun `offers only files that can chat`() {
        val json = """{"sha":"s","siblings":[{"rfilename":"a-Q4_0.gguf","size":2000000000,"lfs":{"sha256":"${"a".repeat(64)}"}},
            {"rfilename":"mmproj-a.gguf","size":900000000},{"rfilename":"a-00001-of-00002.gguf","size":900000000},{"rfilename":"README.md","size":1}]}"""
        val m = Modelle.leseDateien("wer/was", json).single()
        assertEquals("wer~was~a-Q4_0.gguf", m.schluessel)
        assertEquals(64, m.sha256!!.length)
    }
}
