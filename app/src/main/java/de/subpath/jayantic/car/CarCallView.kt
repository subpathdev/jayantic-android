package de.subpath.jayantic.car

import de.subpath.jayantic.call.CallState
import de.subpath.jayantic.call.CallStatus
import de.subpath.jayantic.call.EndReason
import de.subpath.jayantic.call.Notice

/** The one big button of the car's call screen. */
internal enum class CarCallAction { START, HANG_UP }

/**
 * What the car's call screen shows, derived from the call's status: plain data with no Android
 * types, so the rules (which button, when "interrupt" works, how much text fits) are testable.
 */
internal data class CarCallView(
    val action: CarCallAction,
    val canInterrupt: Boolean,
    val state: CallState,
    val transcript: String?,
    val reply: String?,
    val notice: Notice?,
    val ended: EndReason?,
)

/** Car screens show a few lines while driving; longer text is cut with an ellipsis. */
internal const val CAR_TRANSCRIPT_LIMIT = 100
internal const val CAR_REPLY_LIMIT = 160

internal fun carCallView(status: CallStatus): CarCallView = CarCallView(
    action = if (status.active) CarCallAction.HANG_UP else CarCallAction.START,
    // Only an answer that is being spoken can be stopped; the service names the turn by then.
    canInterrupt = status.state == CallState.SPEAKING,
    state = status.state,
    transcript = status.transcript?.ellipsize(CAR_TRANSCRIPT_LIMIT),
    reply = status.reply?.ellipsize(CAR_REPLY_LIMIT),
    notice = status.notice,
    ended = status.ended,
)

/** At most [limit] characters; a longer text keeps its start and ends with `…`. */
internal fun String.ellipsize(limit: Int): String {
    require(limit > 1) { "limit must leave room for the ellipsis" }
    val text = trim()
    return if (text.length <= limit) text else text.take(limit - 1).trimEnd() + "…"
}
