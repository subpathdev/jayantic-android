package de.subpath.jayantic.call

import java.time.Duration

/** What the client says to the service. The transport maps these to the wire format. */
sealed interface ClientMessage {
    class Hello(
        val platform: String,
        val version: String,
        val language: String,
        val voice: String?,
        val resume: SessionId?,
        val lastTurn: TurnId?,
    ) : ClientMessage

    class SpeechStart(val atMs: Long) : ClientMessage

    /** [hangover] is how long the endpointer waited after the last voiced frame. */
    class SpeechEnd(val atMs: Long, val hangover: Duration) : ClientMessage

    data object SpeechCancel : ClientMessage

    /** Barge-in: [played] is the audio of [turn] that was really heard. */
    class Interrupt(val turn: TurnId, val played: Duration) : ClientMessage

    /** A fresh token of the same person. */
    class Renew(val token: CallToken) : ClientMessage

    data object Ping : ClientMessage

    data object Bye : ClientMessage
}

/** What the service says to the client. */
sealed interface ServerEvent {
    class Ready(
        val session: SessionId,
        val resumed: Boolean,
        val lastTurn: TurnId?,
        val outputRate: Int,
        val maxCall: Duration,
        val resumeWindow: Duration,
    ) : ServerEvent

    class State(val state: ServiceState) : ServerEvent

    /** What the service heard; the client shows it but does not log it. */
    class Transcript(val turn: TurnId, val text: String) : ServerEvent

    class ReplyText(val turn: TurnId, val sentence: Int, val text: String) : ServerEvent

    class AudioStart(val turn: TurnId, val sentence: Int, val rate: Int) : ServerEvent

    /** Speech of one answer, 16-bit mono at the rate announced by [AudioStart]. */
    class Audio(val turn: TurnId, val sentence: Int, val samples: ShortArray) : ServerEvent

    class AudioEnd(val turn: TurnId, val sentence: Int) : ServerEvent

    class TurnDone(val turn: TurnId) : ServerEvent

    class TurnCancelled(val turn: TurnId) : ServerEvent

    class TokenExpiring(val inSeconds: Int) : ServerEvent

    data object TokenOk : ServerEvent

    class Failure(val code: ServiceErrorCode, val fatal: Boolean) : ServerEvent

    /** The service ends the call; the close follows. */
    class Bye(val reason: EndReason) : ServerEvent

    data object Pong : ServerEvent

    /** The connection ended; always the last event. [code] is the WebSocket close code (1006: no close frame). */
    class Closed(val code: Int) : ServerEvent
}
