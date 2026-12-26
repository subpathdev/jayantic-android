package de.subpath.jayantic.voice

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import java.time.Duration
import java.time.Instant
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.CoroutineContext
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sqrt
import kotlin.time.toKotlinDuration

/** Where a voice turn was started from. */
enum class Trigger {
    PHONE_BUTTON,
    CAR_SCREEN,
}

/** How a turn ended. */
enum class Outcome {
    /** The answer was played. */
    ANSWERED,

    /** Nobody spoke, or speech-to-text understood nothing. */
    NO_SPEECH,

    /** The microphone delivered only zeros: Android silences apps that may not record right now. */
    SILENCED,

    /** The microphone could not be opened or failed while reading. */
    MIC_FAILED,

    /** The backend did not become ready, not even after waiting for it. */
    BACKEND_UNAVAILABLE,

    /** Speech-to-text failed or timed out. */
    STT_FAILED,

    /** The language model failed, timed out or answered nothing. */
    LLM_FAILED,

    /** Text-to-speech failed or timed out. */
    TTS_FAILED,

    /** The answer could not be played. */
    PLAYBACK_FAILED,

    /** Another turn was still running. */
    BUSY,
}

/** What a running turn is doing, for the screens. */
enum class Phase {
    IDLE,
    LISTENING,
    WAKING_UP,
    TRANSCRIBING,
    THINKING,
    SPEAKING,
}

/**
 * The state of the current turn. A plain record without rules.
 *
 * @property backendWaking the backend is asleep and being woken (it can be while listening).
 */
data class TurnStatus(val phase: Phase, val backendWaking: Boolean = false) {
    companion object {
        val IDLE = TurnStatus(Phase.IDLE)
    }
}

/**
 * Time limits of a turn. A plain settings record; it checks the values once.
 *
 * @property wakeNotice how long the backend may take to answer before the turn says it is waking up.
 * @property wake how long to wait for the backend, including waking it (about 45 s observed).
 * @property speechToText one transcription.
 * @property answer the whole answer from the model, including loading the model.
 * @property sentence speaking one sentence.
 * @property announcement saying a notice such as [Cue.WAKING_UP].
 */
class TurnTimeouts(
    val wakeNotice: Duration = Duration.ofMillis(1_500),
    val wake: Duration = Duration.ofSeconds(90),
    val speechToText: Duration = Duration.ofSeconds(30),
    val answer: Duration = Duration.ofSeconds(120),
    val sentence: Duration = Duration.ofSeconds(30),
    val announcement: Duration = Duration.ofSeconds(10),
) {
    init {
        for (d in listOf(wakeNotice, wake, speechToText, answer, sentence, announcement)) {
            require(d.isPositive) { "timeouts must be positive" }
        }
        require(wakeNotice < wake) { "wakeNotice must be shorter than wake" }
    }
}

/**
 * How a turn behaves. A plain settings record.
 *
 * @property instructions the system prompt for the model.
 */
class TurnSettings(
    val language: Language = Language.GERMAN,
    val instructions: String = DEFAULT_INSTRUCTIONS,
    val endpointing: Endpointing = Endpointing(),
    val timeouts: TurnTimeouts = TurnTimeouts(),
) {
    init {
        require(instructions.isNotBlank()) { "instructions must not be blank" }
    }

    companion object {
        const val DEFAULT_INSTRUCTIONS =
            "Du bist Jayantic, ein Sprachassistent, der im Auto vorgelesen wird. " +
                "Antworte in der Sprache der Frage, kurz und gesprochen: höchstens drei Sätze, " +
                "kein Markdown, keine Listen, keine Emojis, Zahlen so, wie man sie spricht."
    }
}

/**
 * The result of one turn. A plain record without rules, so it stays a data class. Durations
 * of stages that did not run are null.
 *
 * @property startLatency tap to the start of the turn.
 * @property firstSampleLatency start of the turn to the first microphone samples.
 * @property recorded length of the recording.
 * @property peak loudest sample, 0.0 to 1.0.
 * @property rms root mean square over all samples, 0.0 to 1.0.
 * @property wake start of the turn until the backend answered, only if it had to be woken.
 * @property speechToText the transcription.
 * @property firstToken question sent to the model until its first text.
 * @property answer question sent to the model until its last text.
 * @property textToSpeech all sentences spoken, summed.
 * @property firstAudio end of the recording until the answer started playing: the user's wait.
 * @property total tap until the answer was heard to the end (or the turn failed).
 * @property transcript and [answer] text: shown on the phone only, never logged.
 */
data class TurnResult(
    val trigger: Trigger,
    val microphone: String,
    val outcome: Outcome,
    val lockedAtStart: Boolean,
    val requestedAt: Instant,
    val startedAt: Instant,
    val startLatency: Duration,
    val firstSampleLatency: Duration?,
    val recorded: Duration,
    val peak: Double,
    val rms: Double,
    val wake: Duration?,
    val speechToText: Duration?,
    val firstToken: Duration?,
    val answer: Duration?,
    val textToSpeech: Duration?,
    val firstAudio: Duration?,
    val total: Duration,
    val transcript: Transcript?,
    val answerText: String?,
    val error: String?,
) {
    /** One line for logcat and the screens. Never contains what was said. */
    fun summary(): String = buildString {
        append("$trigger via $microphone: $outcome")
        append(if (lockedAtStart) ", locked" else ", unlocked")
        append(", start +${startLatency.toMillis()} ms")
        firstSampleLatency?.let { append(", first sample +${it.toMillis()} ms") }
        append(", ${recorded.toMillis()} ms recorded")
        append(String.format(Locale.ROOT, ", peak %.3f, rms %.4f", peak, rms))
        wake?.let { append(", wake ${it.toMillis()} ms") }
        speechToText?.let { append(", stt ${it.toMillis()} ms") }
        firstToken?.let { append(", llm first ${it.toMillis()} ms") }
        answer?.let { append(", llm ${it.toMillis()} ms") }
        textToSpeech?.let { append(", tts ${it.toMillis()} ms") }
        firstAudio?.let { append(", first audio ${it.toMillis()} ms") }
        append(", total ${total.toMillis()} ms")
        error?.let { append(", error: $it") }
    }
}

/** One voice turn: listen, understand, answer, speak. */
interface VoiceTurn {
    /** What the current turn is doing; [TurnStatus.IDLE] between turns. */
    val status: StateFlow<TurnStatus>

    /**
     * Listens on [microphone] until the user stops speaking, has the answer spoken, appends the
     * result to the turn log and returns it. One turn at a time; a second one ends as [Outcome.BUSY].
     */
    suspend fun run(trigger: Trigger, requestedAt: Instant, microphone: Microphone): TurnResult
}

/** The ports a [VoiceTurn] uses. A plain holder without rules. */
class VoicePorts(
    val backend: Backend,
    val speechToText: SpeechToText,
    val chatModel: ChatModel,
    val textToSpeech: TextToSpeech,
    val player: AudioPlayer,
    val announcer: Announcer,
    val lockState: LockState,
    val log: TurnLog,
    val clock: Clock,
)

/**
 * Creates a [VoiceTurn]. Blocking microphone reads run on [io]; everything else only suspends.
 */
fun newVoiceTurn(ports: VoicePorts, settings: TurnSettings, io: CoroutineContext): VoiceTurn =
    PipelineVoiceTurn(ports, settings, io)

private class PipelineVoiceTurn(
    private val ports: VoicePorts,
    private val settings: TurnSettings,
    private val io: CoroutineContext,
) : VoiceTurn {
    private val clock = ports.clock
    private val timeouts = settings.timeouts
    private val running = AtomicBoolean(false)
    private val state = MutableStateFlow(TurnStatus.IDLE)

    override val status: StateFlow<TurnStatus> = state.asStateFlow()

    override suspend fun run(trigger: Trigger, requestedAt: Instant, microphone: Microphone): TurnResult {
        val turn = Turn(trigger, microphone.name, ports.lockState.isLocked(), requestedAt, clock.now())
        if (!running.compareAndSet(false, true)) {
            return turn.finish(Outcome.BUSY, "another turn is running").also(ports.log::append)
        }
        try {
            val result = coroutineScope {
                try {
                    execute(turn, microphone)
                } finally {
                    // The backend and model preparation must not outlive the turn.
                    coroutineContext.cancelChildren()
                }
            }
            return result.also(ports.log::append)
        } finally {
            state.value = TurnStatus.IDLE
            running.set(false)
        }
    }

    private suspend fun CoroutineScope.execute(turn: Turn, microphone: Microphone): TurnResult {
        state.value = TurnStatus(Phase.LISTENING)

        // Wake the backend and load the model while the user speaks.
        val ready = async { awaitBackend(turn) }
        launch { prepareModel() }
        val waking = CompletableDeferred<Unit>()
        launch {
            delay(timeouts.wakeNotice.toKotlinDuration())
            if (ready.isActive) {
                waking.complete(Unit)
                state.update { it.copy(backendWaking = true) }
            }
        }

        val capture = try {
            withContext(io) { record(microphone, turn) }
        } catch (e: MicrophoneUnavailableException) {
            return turn.finish(Outcome.MIC_FAILED, e.message)
        }
        turn.capture = capture
        turn.recordedAt = clock.now()
        capture.failure?.let { return turn.finish(Outcome.MIC_FAILED, it) }
        if (capture.peak == 0) return turn.finish(Outcome.SILENCED, null)
        if (capture.endpoint == Endpoint.NO_SPEECH) return turn.finish(Outcome.NO_SPEECH, "no speech heard")

        // The notice is said only now: while the user speaks, the microphone would hear it.
        var announcement: Job? = null
        val stillWaking = select {
            ready.onAwait { false }
            waking.onAwait { true }
        }
        if (stillWaking) {
            state.value = TurnStatus(Phase.WAKING_UP, backendWaking = true)
            announcement = launch {
                withTimeoutOrNull(timeouts.announcement.toKotlinDuration()) { ports.announcer.announce(Cue.WAKING_UP) }
            }
        }
        val serverError = ready.await()
        if (waking.isCompleted) turn.wake = between(turn.startedAt, turn.readyAt)
        serverError?.let { return turn.finish(Outcome.BACKEND_UNAVAILABLE, it) }

        return try {
            answer(turn, capture.clip(), announcement)
        } catch (e: StageFailure) {
            turn.finish(e.outcome, e.message)
        }
    }

    /** Waits for the backend; returns null when it answers, or why it didn't. */
    private suspend fun awaitBackend(turn: Turn): String? {
        val error = try {
            withTimeout(timeouts.wake.toKotlinDuration()) { ports.backend.prepare() }
            null
        } catch (e: TimeoutCancellationException) {
            "backend not ready after ${timeouts.wake.seconds} s"
        } catch (e: ServiceException) {
            "backend: ${e.message}"
        }
        turn.readyAt = clock.now()
        return error
    }

    private suspend fun prepareModel() {
        try {
            withTimeout((timeouts.wake + timeouts.answer).toKotlinDuration()) { ports.chatModel.prepare() }
        } catch (_: TimeoutCancellationException) {
            // Only a head start; the answer loads the model anyway.
        } catch (_: ServiceException) {
            // Same.
        }
    }

    private suspend fun record(microphone: Microphone, turn: Turn): Capture {
        val endpointer = Endpointer(settings.endpointing, microphone.sampleRate)
        val capture = Capture(microphone.sampleRate)
        val frame = ShortArray(microphone.sampleRate.hz / 10)
        microphone.open().use { stream ->
            while (true) {
                currentCoroutineContext().ensureActive()
                val n = stream.read(frame)
                if (n < 0) {
                    capture.failure = "read failed with code $n"
                    return capture
                }
                if (n == 0) continue
                if (turn.firstSampleAt == null) turn.firstSampleAt = clock.now()
                val level = Level.of(capture.add(frame, n).coerceIn(0.0, 1.0))
                val endpoint = endpointer.feed(n, level)
                if (endpoint != Endpoint.CONTINUE) {
                    capture.endpoint = endpoint
                    return capture
                }
            }
        }
    }

    private suspend fun answer(turn: Turn, recording: AudioClip, announcement: Job?): TurnResult {
        state.value = TurnStatus(Phase.TRANSCRIBING)
        val sttStart = clock.now()
        val transcript = stage(Outcome.STT_FAILED, timeouts.speechToText, "speech-to-text") {
            ports.speechToText.transcribe(recording, settings.language)
        }
        turn.speechToText = between(sttStart, clock.now())
        turn.transcript = transcript ?: return turn.finish(Outcome.NO_SPEECH, "nothing understood")

        state.value = TurnStatus(Phase.THINKING)
        coroutineScope {
            val sentences = Channel<Sentence>(Channel.UNLIMITED)
            val clips = Channel<AudioClip>(CLIPS_AHEAD)
            launch { think(turn, transcript, sentences) }
            launch { speak(turn, sentences, clips) }
            play(turn, clips, announcement)
        }
        return turn.finish(Outcome.ANSWERED, null)
    }

    private suspend fun think(turn: Turn, question: Transcript, sentences: Channel<Sentence>) {
        val askedAt = clock.now()
        val text = StringBuilder()
        stage(Outcome.LLM_FAILED, timeouts.answer, "model") {
            val splitter = SentenceSplitter()
            ports.chatModel.answer(settings.instructions, question).collect { piece ->
                if (turn.firstToken == null) turn.firstToken = between(askedAt, clock.now())
                text.append(piece)
                splitter.add(piece).forEach { sentences.send(it) }
            }
            splitter.finish()?.let { sentences.send(it) }
        }
        turn.answer = between(askedAt, clock.now())
        turn.answerText = text.toString().trim()
        sentences.close()
    }

    private suspend fun speak(turn: Turn, sentences: Channel<Sentence>, clips: Channel<AudioClip>) {
        var spent = Duration.ZERO
        for (sentence in sentences) {
            val start = clock.now()
            val clip = stage(Outcome.TTS_FAILED, timeouts.sentence, "text-to-speech") {
                ports.textToSpeech.synthesize(sentence)
            }
            spent += between(start, clock.now())
            turn.textToSpeech = spent
            clips.send(clip)
        }
        clips.close()
    }

    private suspend fun play(turn: Turn, clips: Channel<AudioClip>, announcement: Job?) {
        var playback: Playback? = null
        try {
            for (clip in clips) {
                if (playback == null) {
                    // Don't talk over the "waking up" notice.
                    announcement?.join()
                    playback = audio("open the audio output") { ports.player.open() }
                    turn.firstAudio = between(turn.recordedAt, clock.now())
                    state.value = TurnStatus(Phase.SPEAKING)
                }
                audio("play") { playback.play(clip) }
            }
            if (playback == null) throw StageFailure(Outcome.LLM_FAILED, "model: empty answer")
            audio("play") { playback.drain() }
        } finally {
            playback?.close()
        }
    }

    private suspend fun <T> stage(outcome: Outcome, timeout: Duration, what: String, block: suspend () -> T): T =
        try {
            withTimeout(timeout.toKotlinDuration()) { block() }
        } catch (e: TimeoutCancellationException) {
            throw StageFailure(outcome, "$what timed out after ${timeout.seconds} s")
        } catch (e: ServiceException) {
            throw StageFailure(outcome, "$what: ${e.message}")
        }

    private inline fun <T> audio(what: String, block: () -> T): T =
        try {
            block()
        } catch (e: AudioOutputException) {
            throw StageFailure(Outcome.PLAYBACK_FAILED, "$what: ${e.message}")
        }

    /** Ends a stage with [outcome]; caught in [execute]. */
    private class StageFailure(val outcome: Outcome, message: String) : Exception(message)

    /** Measurements of the turn in progress. Each field is written by one coroutine only. */
    private inner class Turn(
        val trigger: Trigger,
        val microphone: String,
        val locked: Boolean,
        val requestedAt: Instant,
        val startedAt: Instant,
    ) {
        var firstSampleAt: Instant? = null
        var capture: Capture? = null
        var recordedAt: Instant = startedAt
        @Volatile
        var readyAt: Instant = startedAt
        var wake: Duration? = null
        var speechToText: Duration? = null
        var transcript: Transcript? = null
        var firstToken: Duration? = null
        var answer: Duration? = null
        var answerText: String? = null
        var textToSpeech: Duration? = null
        var firstAudio: Duration? = null

        fun finish(outcome: Outcome, error: String?): TurnResult {
            val c = capture
            return TurnResult(
                trigger = trigger,
                microphone = microphone,
                outcome = outcome,
                lockedAtStart = locked,
                requestedAt = requestedAt,
                startedAt = startedAt,
                startLatency = between(requestedAt, startedAt),
                firstSampleLatency = firstSampleAt?.let { between(startedAt, it) },
                recorded = c?.recorded ?: Duration.ZERO,
                peak = c?.let { it.peak / FULL_SCALE }?.coerceAtMost(1.0) ?: 0.0,
                rms = c?.let { it.rms() / FULL_SCALE }?.coerceAtMost(1.0) ?: 0.0,
                wake = wake,
                speechToText = speechToText,
                firstToken = firstToken,
                answer = answer,
                textToSpeech = textToSpeech,
                firstAudio = firstAudio,
                total = between(requestedAt, clock.now()),
                transcript = transcript,
                answerText = answerText,
                error = error,
            )
        }
    }

    private companion object {
        const val FULL_SCALE = Short.MAX_VALUE.toDouble()

        /** Sentences spoken ahead of the one playing. */
        const val CLIPS_AHEAD = 2

        fun between(from: Instant, to: Instant): Duration = Duration.between(from, to)
    }
}

/** The samples recorded so far, with their level. */
private class Capture(private val rate: SampleRate) {
    private var pcm = ShortArray(rate.hz)
    private var size = 0
    var peak = 0
        private set
    private var sumOfSquares = 0.0
    var endpoint: Endpoint? = null
    var failure: String? = null

    val recorded: Duration get() = Duration.ofMillis(size * 1000L / rate.hz)

    /** Appends [n] samples from [frame] and returns the frame's RMS level, 0.0 to 1.0. */
    fun add(frame: ShortArray, n: Int): Double {
        if (size + n > pcm.size) pcm = pcm.copyOf(max(pcm.size * 2, size + n))
        frame.copyInto(pcm, size, 0, n)
        size += n
        var frameSquares = 0.0
        for (i in 0 until n) {
            val s = frame[i].toInt()
            peak = max(peak, abs(s))
            frameSquares += s.toDouble() * s
        }
        sumOfSquares += frameSquares
        return sqrt(frameSquares / n) / Short.MAX_VALUE
    }

    fun rms(): Double = if (size == 0) 0.0 else sqrt(sumOfSquares / size)

    fun clip(): AudioClip = AudioClip(rate, pcm.copyOf(size))
}
