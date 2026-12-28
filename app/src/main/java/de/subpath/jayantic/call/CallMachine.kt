package de.subpath.jayantic.call

import de.subpath.jayantic.voice.SampleRate
import java.time.Duration
import java.time.Instant

/** Everything that can happen to a call, in the order the session reports it. */
internal sealed interface Input {
    class Begin(val now: Instant) : Input

    class Server(val event: ServerEvent, val now: Instant) : Input

    /** One microphone frame; [speakerBusy] says whether the speaker still plays the assistant. */
    class Mic(val frame: ShortArray, val now: Instant, val speakerBusy: Boolean) : Input

    class ConnectFailed(val failure: ConnectFailure, val now: Instant) : Input

    class Environment(val event: EnvironmentEvent, val now: Instant) : Input

    /** What the microphone does to the signal and where the sound goes. */
    class Audio(val processing: SignalProcessing?, val route: Route) : Input

    class AudioFailed(val reason: EndReason) : Input

    data object HangUp : Input

    /** The user asked to stop the answer without speaking (a button). */
    data object Interrupt : Input
}

/** What the session must do. Effects of one input run in order. */
internal sealed interface Effect {
    /** Connects after [after]; replaces a connect that is still waiting. [resume] is null for a new call. */
    class Connect(val after: Duration, val resume: SessionId?, val lastTurn: TurnId?) : Effect

    class Send(val message: ClientMessage) : Effect

    class SendAudio(val frames: List<ShortArray>) : Effect

    class Play(val turn: TurnId, val rate: SampleRate, val samples: ShortArray) : Effect

    /** Stops playback at once; if [turn] is set, tells the service how much of it was played. */
    class Barge(val turn: TurnId?) : Effect

    /** Fetches a fresh token and sends it; [attempt] counts from 1, [after] delays the try. */
    class Renew(val after: Duration) : Effect

    class Finish(val reason: EndReason) : Effect

    class Log(val text: String) : Effect
}

/**
 * The rules of a call as a state machine without I/O: it takes [Input]s, returns [Effect]s and
 * keeps the [status]. Barge-in, reconnect with backoff, token renewal and the endings are
 * decided here; the session only executes the effects. Not thread-safe: one coroutine drives it.
 */
internal class CallMachine(private val settings: CallSettings, private val detector: SpeechDetector) {
    private var state = CallState.IDLE
    private var serverState = ServiceState.UNKNOWN
    private var connected = false
    private var ended = false
    private var hangingUp = false
    private var paused = false
    private var muted = false
    private var bargeAllowed = true
    private var startedAt: Instant? = null
    private var begun: Instant? = null

    private var session: SessionId? = null
    private var lastTurn: TurnId? = null
    private var outputRate = 22_050
    private var rates = HashMap<Pair<TurnId, Int>, Int>()

    private var answerTurn: TurnId? = null
    private var discardUpTo: TurnId? = null
    private var awaitingAnswer = false

    /** We interrupted before the service named the turn: its late messages are dropped until it says it is cancelled. */
    private var awaitingCancel = false
    private var voiceEnd: Instant? = null

    private var attempt = 0
    private var reconnectingSince: Instant? = null
    private var everReady = false
    private var failedTokens = 0
    private var renewRetries = 0
    private var byeReason: EndReason? = null

    private var transcript: String? = null
    private var reply: String? = null
    private var notice: Notice? = null
    private var firstAudio: Duration? = null
    private var route: Route? = null
    private var processing: SignalProcessing? = null
    private var endReason: EndReason? = null

    fun status() = CallStatus(
        state = state, startedAt = startedAt, transcript = transcript, reply = reply,
        notice = if (paused) Notice.PAUSED else notice, reconnectAttempt = attempt,
        route = route, processing = processing, firstAudio = firstAudio, ended = endReason,
    )

    fun handle(input: Input): List<Effect> {
        if (ended) return emptyList()
        return when (input) {
            is Input.Begin -> begin(input.now)
            is Input.Server -> server(input.event, input.now)
            is Input.Mic -> mic(input)
            is Input.ConnectFailed -> connectFailed(input)
            is Input.Environment -> environment(input.event, input.now)
            is Input.Audio -> audio(input)
            is Input.AudioFailed -> finish(input.reason)
            Input.Interrupt -> interrupt()
            Input.HangUp -> {
                hangingUp = true
                finish(EndReason.USER)
            }
        }
    }

    private fun begin(now: Instant): List<Effect> {
        begun = now
        state = CallState.CONNECTING
        return listOf(Effect.Connect(Duration.ZERO, null, null))
    }

    private fun audio(input: Input.Audio): List<Effect> {
        processing = input.processing ?: processing
        route = input.route
        bargeAllowed = processing?.echoCancellation == true || input.route.headset
        return listOf(Effect.Log("audio: route=${input.route} $processing bargeIn=$bargeAllowed"))
    }

    // --- microphone: endpointing and barge-in ---

    private fun mic(input: Input.Mic): List<Effect> {
        if (!connected || paused) return emptyList()
        // Muted is silence, not a stop: a running utterance ends by itself.
        val frame = if (muted) ShortArray(input.frame.size) else input.frame
        val busy = serverState == ServiceState.THINKING || serverState == ServiceState.SPEAKING ||
            awaitingAnswer || input.speakerBusy
        // Without echo cancellation and without a headset the assistant would hear itself:
        // half duplex, the microphone is ignored while it speaks.
        if (busy && !bargeAllowed && !detector.inSpeech) return emptyList()
        detector.bargeIn(busy)
        return when (val d = detector.feed(frame)) {
            Detection.Silence -> emptyList()
            is Detection.Started -> speechStarted(d.frames, busy, input.now)
            Detection.Speech -> listOf(Effect.SendAudio(listOf(frame)))
            is Detection.Ended -> {
                awaitingCancel = false
                awaitingAnswer = true
                voiceEnd = input.now.minus(d.quiet)
                state = CallState.THINKING
                listOf(
                    Effect.SendAudio(listOf(frame)),
                    Effect.Send(ClientMessage.SpeechEnd(atMs(input.now), d.quiet)),
                )
            }
            Detection.Dropped -> {
                if (state == CallState.HEARING) state = CallState.LISTENING
                listOf(Effect.Send(ClientMessage.SpeechCancel))
            }
        }
    }

    private fun speechStarted(frames: List<ShortArray>, busy: Boolean, now: Instant): List<Effect> {
        val out = mutableListOf<Effect>()
        if (busy) {
            // Barge-in: stop and flush playback first, then tell the service how much was heard.
            val turn = answerTurn
            awaitingCancel = turn == null
            out += Effect.Barge(turn)
            turn?.let { discardUpTo = maxOf(discardUpTo ?: it, it) }
            answerTurn = null
            awaitingAnswer = false
            voiceEnd = null
            state = CallState.INTERRUPTED
        } else {
            state = CallState.HEARING
        }
        notice = null
        out += Effect.Send(ClientMessage.SpeechStart(atMs(now)))
        out += Effect.SendAudio(frames)
        return out
    }

    /**
     * The button: stops the answer that has a turn, like a barge-in without the user's voice. The
     * service ends in `listening` after the `interrupt` (protocol section 5.1), so no speech follows.
     */
    private fun interrupt(): List<Effect> {
        val turn = answerTurn ?: return emptyList()
        discardUpTo = maxOf(discardUpTo ?: turn, turn)
        answerTurn = null
        awaitingAnswer = false
        voiceEnd = null
        state = CallState.LISTENING
        return listOf(Effect.Barge(turn), Effect.Log("answer interrupted by button"))
    }

    private fun atMs(now: Instant): Long = Duration.between(begun ?: now, now).toMillis()

    // --- the service's messages ---

    private fun server(event: ServerEvent, now: Instant): List<Effect> = when (event) {
        is ServerEvent.Ready -> ready(event, now)
        is ServerEvent.State -> {
            serverState = event.state
            if (event.state == ServiceState.LISTENING) awaitingAnswer = false
            if (!paused) mapState(event.state)?.let { state = it }
            emptyList()
        }
        is ServerEvent.Transcript -> if (awaitingCancel) emptyList() else {
            answerTurn = event.turn
            lastTurn = maxOf(lastTurn ?: event.turn, event.turn)
            transcript = event.text
            reply = null
            emptyList()
        }
        is ServerEvent.ReplyText -> {
            if (discarded(event.turn) || paused || awaitingCancel) {
                emptyList()
            } else {
                reply = if (event.sentence == 0 || reply == null) event.text else "$reply ${event.text}"
                emptyList()
            }
        }
        is ServerEvent.AudioStart -> {
            rates[event.turn to event.sentence] = event.rate
            emptyList()
        }
        is ServerEvent.Audio -> audioFrame(event, now)
        is ServerEvent.AudioEnd -> emptyList()
        is ServerEvent.TurnDone -> {
            rates.keys.removeAll { it.first == event.turn }
            emptyList()
        }
        is ServerEvent.TurnCancelled -> {
            awaitingCancel = false
            discardUpTo = maxOf(discardUpTo ?: event.turn, event.turn)
            if (answerTurn == event.turn) {
                answerTurn = null
                listOf(Effect.Barge(null))
            } else {
                emptyList()
            }
        }
        is ServerEvent.TokenExpiring -> listOf(Effect.Renew(Duration.ZERO))
        ServerEvent.TokenOk -> {
            renewRetries = 0
            emptyList()
        }
        is ServerEvent.Failure -> failure(event)
        is ServerEvent.Bye -> {
            byeReason = event.reason
            emptyList()
        }
        ServerEvent.Pong -> emptyList()
        is ServerEvent.Closed -> closed(event.code, now)
    }

    private fun mapState(s: ServiceState): CallState? = when (s) {
        ServiceState.LISTENING -> CallState.LISTENING
        ServiceState.HEARING -> CallState.HEARING
        ServiceState.THINKING -> CallState.THINKING
        ServiceState.SPEAKING -> CallState.SPEAKING
        ServiceState.INTERRUPTED -> CallState.INTERRUPTED
        ServiceState.RECONNECTING, ServiceState.IDLE, ServiceState.UNKNOWN -> null
    }

    private fun discarded(turn: TurnId) = discardUpTo?.let { turn <= it } == true

    private fun ready(event: ServerEvent.Ready, now: Instant): List<Effect> {
        val lost = !event.resumed && everReady
        connected = true
        attempt = 0
        reconnectingSince = null
        failedTokens = 0
        renewRetries = 0
        byeReason = null
        session = event.session
        outputRate = event.outputRate
        if (startedAt == null) startedAt = now
        everReady = true
        state = CallState.LISTENING
        serverState = ServiceState.LISTENING
        awaitingAnswer = false
        detector.reset()
        if (lost) {
            notice = Notice.SESSION_RESTARTED
            answerTurn = null
            lastTurn = null
            discardUpTo = null
        }
        return listOf(Effect.Log("ready resumed=${event.resumed} outputRate=${event.outputRate}"))
    }

    private fun audioFrame(event: ServerEvent.Audio, now: Instant): List<Effect> {
        if (discarded(event.turn) || paused || awaitingCancel) return emptyList()
        answerTurn = maxOf(answerTurn ?: event.turn, event.turn)
        val out = mutableListOf<Effect>()
        voiceEnd?.let {
            val wait = Duration.between(it, now)
            firstAudio = wait
            voiceEnd = null
            out += Effect.Log("first audio ${wait.toMillis()} ms after the last word")
        }
        val rate = rates[event.turn to event.sentence] ?: outputRate
        out += Effect.Play(event.turn, SampleRate.of(rate), event.samples)
        return out
    }

    private fun failure(event: ServerEvent.Failure): List<Effect> = when (event.code) {
        ServiceErrorCode.TOKEN_INVALID ->
            if (renewRetries++ < settings.tokenRetries) {
                listOf(Effect.Renew(settings.tokenRetry))
            } else {
                listOf(Effect.Log("token renewal failed ${settings.tokenRetries} times"))
            }
        ServiceErrorCode.STT_FAILED, ServiceErrorCode.MODEL_FAILED, ServiceErrorCode.TTS_FAILED -> {
            notice = Notice.ANSWER_FAILED
            awaitingAnswer = false
            emptyList()
        }
        else -> listOf(Effect.Log("service error ${event.code} fatal=${event.fatal}"))
    }

    // --- connection loss, reconnect and endings ---

    private fun closed(code: Int, now: Instant): List<Effect> {
        connected = false
        val lostAudio = flushAfterDrop()
        val action = closeAction(code, byeReason)
        // A connection that never became ready is a failed connect, not a call to resume.
        if (!everReady && action !is CloseAction.End) return lostAudio + finish(EndReason.CONNECT_FAILED, send = false)
        return when (action) {
            is CloseAction.End -> lostAudio + finish(action.reason, send = false)
            CloseAction.Restart -> {
                session = null
                lastTurn = null
                lostAudio + reconnect(now, "session not found, starting a new call")
            }
            CloseAction.Resume -> {
                if (code == CLOSE_TOKEN_EXPIRED && ++failedTokens > 1) {
                    lostAudio + finish(EndReason.TOKEN_EXPIRED, send = false)
                } else {
                    lostAudio + reconnect(now, "connection closed with $code")
                }
            }
        }
    }

    /** After a drop an answer is cut off: discard what was not played, drop a running utterance. */
    private fun flushAfterDrop(): List<Effect> {
        val out = mutableListOf<Effect>(Effect.Barge(null))
        answerTurn?.let { discardUpTo = maxOf(discardUpTo ?: it, it) }
        lastTurn?.let { discardUpTo = maxOf(discardUpTo ?: it, it) }
        answerTurn = null
        awaitingAnswer = false
        voiceEnd = null
        detector.reset()
        return out
    }

    private fun reconnect(now: Instant, why: String): List<Effect> {
        val since = reconnectingSince ?: now.also { reconnectingSince = it }
        if (Duration.between(since, now) >= settings.reconnectWindow) {
            return finish(EndReason.CONNECTION_LOST, send = false)
        }
        state = CallState.RECONNECTING
        val delay = settings.delayBefore(attempt)
        attempt++
        return listOf(Effect.Log("$why; reconnect attempt $attempt in ${delay.toMillis()} ms"), Effect.Connect(delay, session, lastTurn))
    }

    private fun connectFailed(input: Input.ConnectFailed): List<Effect> = when (input.failure) {
        ConnectFailure.UNAUTHORIZED -> finish(EndReason.UNAUTHORIZED, send = false)
        ConnectFailure.NOT_ALLOWED -> finish(EndReason.NOT_ALLOWED, send = false)
        ConnectFailure.BUSY -> finish(EndReason.BUSY, send = false)
        ConnectFailure.PROTOCOL -> finish(EndReason.PROTOCOL_ERROR, send = false)
        ConnectFailure.UNREACHABLE ->
            if (everReady) reconnect(input.now, "connect failed") else finish(EndReason.CONNECT_FAILED, send = false)
    }

    private fun finish(reason: EndReason, send: Boolean = true): List<Effect> {
        ended = true
        state = CallState.ENDED
        endReason = reason
        val out = mutableListOf<Effect>()
        if (send && connected) out += Effect.Send(ClientMessage.Bye)
        out += Effect.Barge(null)
        out += Effect.Finish(reason)
        connected = false
        return out
    }

    // --- hold, mute, route and network ---

    private fun environment(event: EnvironmentEvent, now: Instant): List<Effect> = when (event) {
        EnvironmentEvent.Held -> pause()
        EnvironmentEvent.Resumed -> {
            paused = false
            emptyList()
        }
        is EnvironmentEvent.Muted -> {
            muted = event.muted
            listOf(Effect.Log("muted=${event.muted}"))
        }
        is EnvironmentEvent.RouteChanged -> audio(Input.Audio(null, event.route))
        EnvironmentEvent.NetworkChanged ->
            if (state == CallState.RECONNECTING) {
                attempt = 0
                listOf(Effect.Log("network changed: reconnecting at once"), Effect.Connect(Duration.ZERO, session, lastTurn))
            } else {
                emptyList()
            }
    }

    /** The call is on hold: stop what plays, drop a running utterance, ignore the microphone. */
    private fun pause(): List<Effect> {
        if (paused) return emptyList()
        paused = true
        val out = mutableListOf<Effect>()
        val turn = answerTurn
        out += Effect.Barge(turn)
        turn?.let { discardUpTo = maxOf(discardUpTo ?: it, it) }
        answerTurn = null
        if (detector.inSpeech) {
            detector.reset()
            out += Effect.Send(ClientMessage.SpeechCancel)
        }
        return out
    }

    private companion object {
        const val CLOSE_TOKEN_EXPIRED = 4401
    }
}

/** What to do when the connection closed with [code]. */
internal sealed interface CloseAction {
    class End(val reason: EndReason) : CloseAction

    /** Reconnect with the session id. */
    data object Resume : CloseAction

    /** The service forgot the call: start a new one. */
    data object Restart : CloseAction
}

/** The close codes of the protocol (section 9); [bye] is the reason of the last `bye` message. */
internal fun closeAction(code: Int, bye: EndReason?): CloseAction = when (code) {
    1000 -> CloseAction.End(bye ?: EndReason.SERVICE_ENDED)
    4403 -> CloseAction.End(EndReason.NOT_ALLOWED)
    4404 -> CloseAction.Restart
    4409 -> CloseAction.End(EndReason.REPLACED)
    4410 -> CloseAction.End(EndReason.MAX_DURATION)
    4411 -> CloseAction.End(EndReason.IDLE)
    4400, 4429 -> CloseAction.End(EndReason.PROTOCOL_ERROR)
    4503 -> CloseAction.End(EndReason.BUSY)
    // 1001 shutdown, 1006 lost, 4401 token, 4408 hello timeout, 4500 internal, anything else
    else -> CloseAction.Resume
}
