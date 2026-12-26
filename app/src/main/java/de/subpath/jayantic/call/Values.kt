package de.subpath.jayantic.call

import java.time.Duration

/** Identifies a call at the service, for a resume. Treated like a secret: prints redacted. */
class SessionId private constructor(private val id: String) {
    /** The wire value. */
    fun value(): String = id

    override fun toString(): String = "SessionId(redacted)"

    override fun equals(other: Any?): Boolean = other is SessionId && other.id == id

    override fun hashCode(): Int = id.hashCode()

    companion object {
        /** Returns null for a blank id or one with white space. */
        fun parse(text: String): SessionId? =
            text.takeIf { it.isNotEmpty() && it.none(Char::isWhitespace) }?.let(::SessionId)
    }
}

/** The number of an exchange within a call, counted from 1 and never reused. Created through [of]. */
@JvmInline
value class TurnId private constructor(val number: Long) : Comparable<TurnId> {
    override fun compareTo(other: TurnId): Int = number.compareTo(other.number)

    override fun toString(): String = "turn $number"

    companion object {
        /** Throws [IllegalArgumentException] below 1. */
        fun of(number: Long): TurnId {
            require(number >= 1) { "turn ids start at 1" }
            return TurnId(number)
        }
    }
}

/** An access token for the call service. Prints redacted so it never lands in a log. */
class CallToken private constructor(private val secret: String) {
    /** The token itself, for the `Authorization` header and the `token` message. */
    fun reveal(): String = secret

    override fun toString(): String = "CallToken(redacted)"

    override fun equals(other: Any?): Boolean = other is CallToken && other.secret == secret

    override fun hashCode(): Int = secret.hashCode()

    companion object {
        /** Rejects blank tokens and tokens with white space or control characters. */
        fun parse(text: String): CallToken {
            require(text.isNotEmpty() && text.none { it.isWhitespace() || it.isISOControl() }) {
                "token must be non-empty without white space"
            }
            return CallToken(text)
        }
    }
}

/** The client's view of the call. */
enum class CallState {
    IDLE,
    CONNECTING,

    /** Nothing is going on; the user may speak. */
    LISTENING,

    /** The user is speaking. */
    HEARING,

    /** The service is working on the answer. */
    THINKING,

    /** The answer is playing. */
    SPEAKING,

    /** The user cut the answer off; the next utterance follows. */
    INTERRUPTED,

    /** The connection dropped; the call is being resumed. */
    RECONNECTING,
    ENDED,
}

/** The state the service reports. Unknown values are [UNKNOWN] and ignored. */
enum class ServiceState { LISTENING, HEARING, THINKING, SPEAKING, INTERRUPTED, RECONNECTING, IDLE, UNKNOWN }

/** Why a call ended. */
enum class EndReason {
    /** The user hung up. */
    USER,

    /** The service's maximum call length (30 minutes) was reached. */
    MAX_DURATION,

    /** The service ended the call after two minutes of silence. */
    IDLE,

    /** The token was not renewed in time and a new one did not help. */
    TOKEN_EXPIRED,

    /** The same person started another call or took this one over. */
    REPLACED,

    /** The service said goodbye for another reason (or closed normally on its own). */
    SERVICE_ENDED,

    /** The service refused the token. */
    UNAUTHORIZED,

    /** The person is not allowed to call. */
    NOT_ALLOWED,

    /** The service holds too many calls. */
    BUSY,

    /** The two sides disagreed on the protocol or the client sent too many frames. */
    PROTOCOL_ERROR,

    /** The first connection failed. */
    CONNECT_FAILED,

    /** The connection was lost and could not be resumed within the window. */
    CONNECTION_LOST,
    MICROPHONE_FAILED,
    SPEAKER_FAILED,

    /** Another app took the audio for good. */
    FOCUS_LOST,

    /** A phone call began. */
    PHONE_CALL,
    NOT_CONFIGURED,
}

/** An error the service reports (`error` message). */
enum class ServiceErrorCode {
    STT_FAILED, MODEL_FAILED, TTS_FAILED, UNSUPPORTED, BAD_FRAME, TOKEN_INVALID, PROTOCOL,
    SESSION_NOT_FOUND, BUSY, INTERNAL, UNKNOWN,
}

/** What went wrong with a connection attempt. */
enum class ConnectFailure { UNAUTHORIZED, NOT_ALLOWED, BUSY, UNREACHABLE, PROTOCOL }

/** Thrown by [CallTransport.connect]. */
class CallConnectException(val failure: ConnectFailure, message: String, cause: Throwable? = null) :
    Exception(message, cause)

/** The microphone or the speaker could not be opened or failed. */
class CallAudioException(message: String, cause: Throwable? = null) : Exception(message, cause)

/** How the audio input is processed by the platform. */
class SignalProcessing(val echoCancellation: Boolean, val noiseSuppression: Boolean) {
    override fun toString(): String = "echoCancellation=$echoCancellation noiseSuppression=$noiseSuppression"
}

/** Where the sound goes and comes from. */
enum class Route(val headset: Boolean) {
    /** Bluetooth or wired headset, or headphones: no acoustic path from speaker to microphone. */
    HEADSET(true),
    EARPIECE(false),
    SPEAKERPHONE(false),

    /**
     * The car's speakers and microphone (Android Auto). The head unit owns this path and its echo
     * cancellation, so the route is not a headset by itself; the microphone reports whether it
     * cancels echo.
     */
    CAR(false),

    /** No communication device could be chosen; the system default is used. */
    DEFAULT(false),
}

/** Timing rules of the client: a plain settings record, checked once. */
class CallSettings(
    val platform: String = "android",
    val version: String = "0",
    val language: String = "de",
    val detector: DetectorSettings = DetectorSettings(),
    val reconnectWindow: Duration = Duration.ofSeconds(60),
    val backoff: List<Duration> = listOf(
        Duration.ZERO, Duration.ofMillis(500), Duration.ofSeconds(1), Duration.ofSeconds(2), Duration.ofSeconds(4),
    ),
    val tokenRetry: Duration = Duration.ofSeconds(3),
    val tokenRetries: Int = 3,
    val readyTimeout: Duration = Duration.ofSeconds(10),
) {
    init {
        require(language.length == 2) { "language is a two-letter code" }
        require(backoff.isNotEmpty() && backoff.none { it.isNegative }) { "backoff needs non-negative steps" }
        require(reconnectWindow.isPositive) { "reconnect window must be positive" }
    }

    /** The wait before reconnect attempt [attempt] (0-based); the last step repeats. */
    fun delayBefore(attempt: Int): Duration = backoff[minOf(attempt, backoff.lastIndex)]
}
