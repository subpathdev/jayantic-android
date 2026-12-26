package de.subpath.jayantic.voice

import org.junit.Assert.assertEquals
import org.junit.Test

class SentenceSplitterTest {
    private class Case(val name: String, val pieces: List<String>, val sentences: List<String>)

    private val cases = listOf(
        Case("one sentence, no end mark", listOf("Hallo Jan"), listOf("Hallo Jan")),
        Case("two sentences in one piece", listOf("Ja. Nein! "), listOf("Ja.", "Nein!")),
        Case("split across pieces", listOf("Die Zug", "spitze ist hoch", ". Sehr", " hoch?"), listOf("Die Zugspitze ist hoch.", "Sehr hoch?")),
        Case("end mark at the end of a piece waits for the next one", listOf("Fertig.", "Weiter"), listOf("Fertig.Weiter")),
        Case("ordinal number is no end", listOf("Am 10. Dezember ist es kalt. Ja."), listOf("Am 10. Dezember ist es kalt.", "Ja.")),
        Case("decimal number is no end", listOf("Es sind 3.5 Grad."), listOf("Es sind 3.5 Grad.")),
        Case("line break ends a sentence", listOf("Erstens\nZweitens"), listOf("Erstens", "Zweitens")),
        Case("markdown is dropped", listOf("**Wichtig:** `ls` ist # gut."), listOf("Wichtig: ls ist  gut.")),
        Case("blank pieces give nothing", listOf("  ", "\n", ""), emptyList()),
        Case("ellipsis ends a sentence", listOf("Hmm… gut"), listOf("Hmm…", "gut")),
    )

    @Test
    fun `cuts answers into sentences`() {
        for (case in cases) {
            val splitter = SentenceSplitter()
            val got = case.pieces.flatMap(splitter::add) + listOfNotNull(splitter.finish())
            assertEquals(case.name, case.sentences, got.map { it.text })
        }
    }
}
