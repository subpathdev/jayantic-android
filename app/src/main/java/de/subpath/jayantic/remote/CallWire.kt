package de.subpath.jayantic.remote

import de.subpath.jayantic.call.ClientMessage
import de.subpath.jayantic.call.EndReason
import de.subpath.jayantic.call.ServerEvent
import de.subpath.jayantic.call.ServiceErrorCode
import de.subpath.jayantic.call.ServiceState
import de.subpath.jayantic.call.SessionId
import de.subpath.jayantic.call.TurnId
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okio.ByteString
import java.time.Duration

/**
 * The call protocol's wire format (docs/protocol.md of the call service), v1. The domain's
 * messages are mapped to and from it here and nowhere else.
 */
internal const val SUBPROTOCOL = "jayantic.call.v1"

private const val KIND_MIC = 1
private const val KIND_SPEECH = 2
private const val HEADER = 7

/** The JSON text of [message]. */
internal fun encode(message: ClientMessage): String = when (message) {
    is ClientMessage.Hello -> buildJsonObject {
        put("type", "hello")
        put("v", 1)
        put("client", buildJsonObject { put("platform", message.platform); put("version", message.version) })
        put("lang", message.language)
        message.voice?.let { put("voice", it) }
        put("audio_in", buildJsonObject { put("codec", "pcm_s16le"); put("rate", 16_000); put("frame_ms", 20) })
        message.resume?.let { put("session_id", it.value()) }
        message.lastTurn?.let { put("last_turn_id", it.number) }
    }
    is ClientMessage.SpeechStart -> buildJsonObject { put("type", "speech.start"); put("t_ms", message.atMs) }
    is ClientMessage.SpeechEnd -> buildJsonObject {
        put("type", "speech.end")
        put("t_ms", message.atMs)
        put("hangover_ms", message.hangover.toMillis())
    }
    ClientMessage.SpeechCancel -> buildJsonObject { put("type", "speech.cancel") }
    is ClientMessage.Interrupt -> buildJsonObject {
        put("type", "interrupt")
        put("turn_id", message.turn.number)
        put("played_ms", message.played.toMillis())
    }
    is ClientMessage.Renew -> buildJsonObject { put("type", "token"); put("access_token", message.token.reveal()) }
    ClientMessage.Ping -> buildJsonObject { put("type", "ping") }
    ClientMessage.Bye -> buildJsonObject { put("type", "bye") }
}.toString()

/** A binary microphone message: kind 1, turn 0, sentence 0, then PCM s16le. */
internal fun encodeAudio(samples: ShortArray): ByteArray {
    val out = ByteArray(HEADER + samples.size * 2)
    out[0] = KIND_MIC.toByte()
    for (i in samples.indices) {
        out[HEADER + 2 * i] = samples[i].toInt().toByte()
        out[HEADER + 2 * i + 1] = (samples[i].toInt() shr 8).toByte()
    }
    return out
}

/** The speech message in [bytes], or null if it is not one or is malformed. */
internal fun decodeAudio(bytes: ByteString): ServerEvent.Audio? {
    if (bytes.size < HEADER || (bytes[0].toInt() and 0xff) != KIND_SPEECH || (bytes.size - HEADER) % 2 != 0) return null
    val turn = ((bytes[1].toLong() and 0xff) shl 24) or ((bytes[2].toLong() and 0xff) shl 16) or
        ((bytes[3].toLong() and 0xff) shl 8) or (bytes[4].toLong() and 0xff)
    if (turn < 1) return null
    val sentence = ((bytes[5].toInt() and 0xff) shl 8) or (bytes[6].toInt() and 0xff)
    val samples = ShortArray((bytes.size - HEADER) / 2) {
        val lo = bytes[HEADER + 2 * it].toInt() and 0xff
        val hi = bytes[HEADER + 2 * it + 1].toInt()
        ((hi shl 8) or lo).toShort()
    }
    return ServerEvent.Audio(TurnId.of(turn), sentence, samples)
}

@Serializable
private class WireServer(
    val type: String,
    val state: String? = null,
    @SerialName("session_id") val sessionId: String? = null,
    val resumed: Boolean = false,
    @SerialName("last_turn_id") val lastTurnId: Long = 0,
    @SerialName("audio_out") val audioOut: WireAudioOut? = null,
    val limits: WireLimits? = null,
    @SerialName("turn_id") val turnId: Long = 0,
    val sentence: Int = 0,
    val text: String = "",
    val rate: Int = 0,
    @SerialName("in_s") val inSeconds: Int = 0,
    val code: String = "",
    val fatal: Boolean = false,
    val reason: String = "",
)

@Serializable
private class WireAudioOut(val rate: Int = 22_050)

@Serializable
private class WireLimits(
    @SerialName("max_call_s") val maxCallSeconds: Long = 0,
    @SerialName("resume_window_s") val resumeWindowSeconds: Long = 60,
)

/** The event in [text], or null for an unknown or malformed message (clients ignore those). */
internal fun decodeEvent(text: String): ServerEvent? {
    val m = try {
        wireJson.decodeFromString(WireServer.serializer(), text)
    } catch (_: SerializationException) {
        return null
    } catch (_: IllegalArgumentException) {
        return null
    }
    val turn = if (m.turnId >= 1) TurnId.of(m.turnId) else null
    return when (m.type) {
        "ready" -> {
            val session = m.sessionId?.let(SessionId::parse) ?: return null
            ServerEvent.Ready(
                session, m.resumed, if (m.lastTurnId >= 1) TurnId.of(m.lastTurnId) else null,
                m.audioOut?.rate ?: 22_050,
                Duration.ofSeconds(m.limits?.maxCallSeconds ?: 0),
                Duration.ofSeconds(m.limits?.resumeWindowSeconds ?: 60),
            )
        }
        "state" -> ServerEvent.State(serviceState(m.state))
        "transcript.final" -> turn?.let { ServerEvent.Transcript(it, m.text) }
        "reply.text" -> turn?.let { ServerEvent.ReplyText(it, m.sentence, m.text) }
        "audio.start" -> turn?.let { ServerEvent.AudioStart(it, m.sentence, m.rate) }?.takeIf { m.rate > 0 }
        "audio.end" -> turn?.let { ServerEvent.AudioEnd(it, m.sentence) }
        "turn.done" -> turn?.let(ServerEvent::TurnDone)
        "turn.cancelled" -> turn?.let(ServerEvent::TurnCancelled)
        "token.expiring" -> ServerEvent.TokenExpiring(m.inSeconds)
        "token.ok" -> ServerEvent.TokenOk
        "error" -> ServerEvent.Failure(errorCode(m.code), m.fatal)
        "bye" -> ServerEvent.Bye(byeReason(m.reason))
        "pong" -> ServerEvent.Pong
        else -> null
    }
}

private fun serviceState(s: String?) = when (s) {
    "listening" -> ServiceState.LISTENING
    "hearing" -> ServiceState.HEARING
    "thinking" -> ServiceState.THINKING
    "speaking" -> ServiceState.SPEAKING
    "interrupted" -> ServiceState.INTERRUPTED
    "reconnecting" -> ServiceState.RECONNECTING
    "idle" -> ServiceState.IDLE
    else -> ServiceState.UNKNOWN
}

private fun errorCode(c: String) = when (c) {
    "stt_failed" -> ServiceErrorCode.STT_FAILED
    "model_failed" -> ServiceErrorCode.MODEL_FAILED
    "tts_failed" -> ServiceErrorCode.TTS_FAILED
    "unsupported" -> ServiceErrorCode.UNSUPPORTED
    "bad_frame" -> ServiceErrorCode.BAD_FRAME
    "token_invalid" -> ServiceErrorCode.TOKEN_INVALID
    "protocol" -> ServiceErrorCode.PROTOCOL
    "session_not_found" -> ServiceErrorCode.SESSION_NOT_FOUND
    "busy" -> ServiceErrorCode.BUSY
    "internal" -> ServiceErrorCode.INTERNAL
    else -> ServiceErrorCode.UNKNOWN
}

private fun byeReason(r: String) = when (r) {
    "max_duration" -> EndReason.MAX_DURATION
    "idle" -> EndReason.IDLE
    "token_expired" -> EndReason.TOKEN_EXPIRED
    "replaced" -> EndReason.REPLACED
    else -> EndReason.SERVICE_ENDED
}

