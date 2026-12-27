package de.subpath.jayantic.handoff

import de.subpath.jayantic.voice.Transcript

/** Whether the text reached the other app. */
enum class HandoffResult {
    OPENED,

    /** The app that should take the text is not installed or doesn't accept it. */
    APP_MISSING,
}

/**
 * Hands what the user said to a chat in another app, where they continue it. Only the text goes
 * over, never the audio or Jayantic's own answer.
 */
interface ChatHandoff {
    fun open(transcript: Transcript): HandoffResult
}
