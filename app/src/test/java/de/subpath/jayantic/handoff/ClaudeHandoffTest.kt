package de.subpath.jayantic.handoff

import de.subpath.jayantic.voice.Transcript
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class ClaudeHandoffTest {
    private val transcript = Transcript.parse("  Wie hoch ist die Zugspitze?  ")!!

    @Test
    fun `shares only the transcript as plain text to the Claude app`() {
        val shares = mutableListOf<TextShare>()

        val result = newClaudeHandoff { shares.add(it) }.open(transcript)

        assertEquals(HandoffResult.OPENED, result)
        assertEquals(
            listOf(TextShare("com.anthropic.claude", "text/plain", "Wie hoch ist die Zugspitze?")),
            shares,
        )
    }

    @Test
    fun `says so when the Claude app does not take the text`() {
        assertEquals(HandoffResult.APP_MISSING, newClaudeHandoff { false }.open(transcript))
    }

    @Test
    fun `a share never prints the text`() {
        val share = TextShare(CLAUDE_PACKAGE, "text/plain", "secret words")

        assertFalse(share.toString().contains("secret"))
    }
}
