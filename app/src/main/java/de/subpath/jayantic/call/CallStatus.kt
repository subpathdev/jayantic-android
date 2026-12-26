package de.subpath.jayantic.call

import java.time.Duration
import java.time.Instant

/** Something the screen may tell the user about the call. */
enum class Notice {
    /** The service lost the call and started a new one: it doesn't remember what was said. */
    SESSION_RESTARTED,

    /** A step of the last answer failed on the service; the user may ask again. */
    ANSWER_FAILED,

    /** The call is paused because another app has the audio. */
    PAUSED,
}

/**
 * What the call screen and the notification show. Plain data, no rules.
 *
 * @property startedAt when the service accepted the call (first `ready`); null before.
 * @property firstAudio the last wait from the user's last word to the first audio of the answer.
 */
data class CallStatus(
    val state: CallState = CallState.IDLE,
    val startedAt: Instant? = null,
    val transcript: String? = null,
    val reply: String? = null,
    val notice: Notice? = null,
    val reconnectAttempt: Int = 0,
    val route: Route? = null,
    val processing: SignalProcessing? = null,
    val firstAudio: Duration? = null,
    val ended: EndReason? = null,
) {
    /** True while the call is going on or being set up. */
    val active: Boolean get() = state != CallState.IDLE && state != CallState.ENDED
}
