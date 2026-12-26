package de.subpath.jayantic.voice

/**
 * Cuts a streamed answer into sentences, so the first one can be read aloud while the model
 * is still writing. A sentence ends at `.`, `!`, `?` or `…` followed by white space, or at a
 * line break. A `.` after a digit doesn't end one ("am 10. Dezember"). Markdown marks
 * (`*`, `#`, `` ` ``) are dropped; the voice would read them out.
 */
internal class SentenceSplitter {
    private val pending = StringBuilder()

    /** Adds the next piece of text and returns the sentences it completed. */
    fun add(piece: String): List<Sentence> {
        pending.append(piece)
        val done = mutableListOf<Sentence>()
        var start = 0
        var i = 0
        while (i < pending.length) {
            val end = endOfSentence(i)
            if (end >= 0) {
                clean(pending.substring(start, end))?.let(done::add)
                start = end
                i = end
            } else {
                i++
            }
        }
        pending.delete(0, start)
        return done
    }

    /** Returns what is left after the last piece, if anything. */
    fun finish(): Sentence? = clean(pending.toString()).also { pending.clear() }

    /** If a sentence ends at [i], returns the index just after it; otherwise -1. */
    private fun endOfSentence(i: Int): Int {
        val c = pending[i]
        if (c == '\n') return i + 1
        if (c !in TERMINATORS) return -1
        // Needs the next character to know whether the sentence ends here.
        val next = pending.getOrNull(i + 1) ?: return -1
        if (!next.isWhitespace()) return -1
        if (c == '.' && i > 0 && pending[i - 1].isDigit()) return -1
        return i + 1
    }

    private fun clean(text: String): Sentence? = Sentence.parse(text.filterNot { it in MARKDOWN })

    private companion object {
        const val TERMINATORS = ".!?…"
        const val MARKDOWN = "*#`"
    }
}
