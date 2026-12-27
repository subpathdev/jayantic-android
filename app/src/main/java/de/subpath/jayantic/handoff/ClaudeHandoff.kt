package de.subpath.jayantic.handoff

import de.subpath.jayantic.voice.Transcript

/** The Claude Android app's package. */
internal const val CLAUDE_PACKAGE = "com.anthropic.claude"

/** A share of plain text to one app: plain data, so what gets sent is testable without Android. */
data class TextShare(
    val packageName: String,
    val mimeType: String,
    val text: String,
) {
    /** The text is what the user said: it never goes into a log. */
    override fun toString(): String = "TextShare($packageName, $mimeType, ${text.length} chars)"
}

/** Port: starts the share. */
fun interface ShareStarter {
    /** Returns false if no activity of that package accepts it. */
    fun start(share: TextShare): Boolean
}

/**
 * The handoff to the Claude app through Android's share mechanism: the app opens a new chat with
 * the text. Nothing from outside can add to an existing chat.
 */
fun newClaudeHandoff(starter: ShareStarter): ChatHandoff = ClaudeHandoff(starter)

private class ClaudeHandoff(private val starter: ShareStarter) : ChatHandoff {
    override fun open(transcript: Transcript): HandoffResult {
        val share = TextShare(CLAUDE_PACKAGE, "text/plain", transcript.text)
        return if (starter.start(share)) HandoffResult.OPENED else HandoffResult.APP_MISSING
    }
}
