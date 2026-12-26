package de.subpath.jayantic.phone

import android.content.Context
import de.subpath.jayantic.R
import de.subpath.jayantic.call.CallState
import de.subpath.jayantic.call.CallStatus
import de.subpath.jayantic.call.EndReason
import de.subpath.jayantic.call.Notice
import de.subpath.jayantic.call.Route

/** The words for the call screen and the notification. */
internal fun CallState.label(context: Context): String = context.getString(
    when (this) {
        CallState.IDLE -> R.string.call_state_idle
        CallState.CONNECTING -> R.string.call_state_connecting
        CallState.LISTENING -> R.string.call_state_listening
        CallState.HEARING -> R.string.call_state_hearing
        CallState.THINKING -> R.string.call_state_thinking
        CallState.SPEAKING -> R.string.call_state_speaking
        CallState.INTERRUPTED -> R.string.call_state_interrupted
        CallState.RECONNECTING -> R.string.call_state_reconnecting
        CallState.ENDED -> R.string.call_state_ended
    },
)

internal fun EndReason.label(context: Context): String = context.getString(
    when (this) {
        EndReason.USER -> R.string.end_user
        EndReason.MAX_DURATION -> R.string.end_max_duration
        EndReason.IDLE -> R.string.end_idle
        EndReason.TOKEN_EXPIRED -> R.string.end_token_expired
        EndReason.REPLACED -> R.string.end_replaced
        EndReason.SERVICE_ENDED -> R.string.end_service_ended
        EndReason.UNAUTHORIZED -> R.string.end_unauthorized
        EndReason.NOT_ALLOWED -> R.string.end_not_allowed
        EndReason.BUSY -> R.string.end_busy
        EndReason.PROTOCOL_ERROR -> R.string.end_protocol_error
        EndReason.CONNECT_FAILED -> R.string.end_connect_failed
        EndReason.CONNECTION_LOST -> R.string.end_connection_lost
        EndReason.MICROPHONE_FAILED -> R.string.end_microphone_failed
        EndReason.SPEAKER_FAILED -> R.string.end_speaker_failed
        EndReason.FOCUS_LOST -> R.string.end_focus_lost
        EndReason.PHONE_CALL -> R.string.end_phone_call
        EndReason.NOT_CONFIGURED -> R.string.end_not_configured
    },
)

internal fun Notice.label(context: Context): String = context.getString(
    when (this) {
        Notice.SESSION_RESTARTED -> R.string.notice_session_restarted
        Notice.ANSWER_FAILED -> R.string.notice_answer_failed
        Notice.PAUSED -> R.string.notice_paused
    },
)

/** "headset, echo cancellation on", or null before the call opened its audio. */
internal fun CallStatus.audioInfo(context: Context): String? {
    val route = route ?: return null
    val name = context.getString(
        when (route) {
            Route.HEADSET -> R.string.route_headset
            Route.EARPIECE -> R.string.route_earpiece
            Route.SPEAKERPHONE -> R.string.route_speakerphone
            Route.CAR -> R.string.route_car
            Route.DEFAULT -> R.string.route_default
        },
    )
    val aec = context.getString(if (processing?.echoCancellation == true) R.string.call_on else R.string.call_off)
    return context.getString(R.string.call_audio_info, name, aec)
}

/** Elapsed time as `m:ss` or `h:mm:ss`. */
internal fun formatElapsed(seconds: Long): String {
    val s = seconds.coerceAtLeast(0)
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s % 3600 / 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
}
