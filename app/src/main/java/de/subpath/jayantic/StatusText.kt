package de.subpath.jayantic

import android.content.Context
import de.subpath.jayantic.voice.Phase
import de.subpath.jayantic.voice.TurnStatus

/** The status line for the phone and car screens; null between turns. */
fun TurnStatus.label(context: Context): String? {
    val id = when (phase) {
        Phase.IDLE -> return null
        Phase.LISTENING -> if (backendWaking) R.string.phase_listening_waking else R.string.phase_listening
        Phase.WAKING_UP -> R.string.phase_waking_up
        Phase.TRANSCRIBING -> R.string.phase_transcribing
        Phase.THINKING -> R.string.phase_thinking
        Phase.SPEAKING -> R.string.phase_speaking
    }
    return context.getString(id)
}
