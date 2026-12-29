package de.subpath.jayantic.voice

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Duration
import java.time.Instant
import kotlin.coroutines.EmptyCoroutineContext

/**
 * The voice turn against fakes, in virtual time: every delay below is a fake service's
 * latency, and the injected clock reads the test scheduler, so durations are exact.
 */
@OptIn(ExperimentalCoroutinesApi::class) // runCurrent
class VoiceTurnTest {
    private val tapped = Instant.ofEpochMilli(0)

    @Test
    fun `answers and measures every stage`() = runTest {
        val h = Harness(this)
        val result = h.turn.run(Trigger.PHONE_BUTTON, tapped, h.mic)

        assertEquals(Outcome.ANSWERED, result.outcome)
        assertNull(result.error)
        assertEquals(Duration.ofMillis(2_000), result.speechToText)
        assertEquals(Duration.ofMillis(150), result.firstToken)
        assertEquals(Duration.ofMillis(900), result.answer)
        // Two sentences at 500 ms each.
        assertEquals(Duration.ofMillis(1_000), result.textToSpeech)
        // stt 2000 + first sentence complete at 450 + its speech 500.
        assertEquals(Duration.ofMillis(2_950), result.firstAudio)
        assertNull("the server was awake", result.wake)
        assertEquals("Wie hoch ist die Zugspitze?", result.transcript?.text)
        assertEquals("Knapp dreitausend Meter. Genau 2962.", result.answerText)
        assertEquals(listOf("Knapp dreitausend Meter.", "Genau 2962."), h.tts.spoken)
        assertEquals(listOf("open", "play 2", "play 2", "drain", "close"), h.events)
        assertEquals(listOf(Language.GERMAN), h.stt.languages)
        assertEquals(TurnSettings.DEFAULT_INSTRUCTIONS, h.chat.instructions)
        assertTrue(h.chat.warmedUp)
        assertEquals(listOf(result), h.log.recent())
        assertEquals(TurnStatus.IDLE, h.turn.status.value)
    }

    @Test
    fun `keeps the probe's recording measurements`() = runTest {
        val h = Harness(this)
        val result = h.turn.run(Trigger.PHONE_BUTTON, tapped, h.mic)

        assertEquals("fake", result.microphone)
        assertEquals(Trigger.PHONE_BUTTON, result.trigger)
        assertTrue(result.lockedAtStart)
        assertEquals(Duration.ZERO, result.startLatency)
        assertEquals(Duration.ZERO, result.firstSampleLatency)
        // 10 loud frames, then 12 quiet frames until 1.2 s of silence: 2.2 s at 100 ms each.
        assertEquals(Duration.ofMillis(2_200), result.recorded)
        assertEquals(LOUD / 32767.0, result.peak, 1e-9)
        assertTrue(result.rms > 0.0)
        assertEquals(1, h.stt.recordings.size)
        assertEquals(35_200, h.stt.recordings[0].sampleCount)
    }

    @Test
    fun `says the server is waking up and waits for it`() = runTest {
        val h = Harness(this, serverDelay = 40_000)
        val phases = mutableListOf<Phase>()
        val watcher = launch { h.turn.status.collect { phases += it.phase } }
        runCurrent()

        val result = h.turn.run(Trigger.PHONE_BUTTON, tapped, h.mic)
        watcher.cancel()

        assertEquals(Outcome.ANSWERED, result.outcome)
        assertEquals(Duration.ofSeconds(40), result.wake)
        assertEquals(listOf(Cue.WAKING_UP), h.announcer.said)
        assertTrue(phases.contains(Phase.WAKING_UP))
        assertEquals("notice before the answer", "announce", h.events.first())
        // The wait for the server counts against the user's wait for the answer.
        assertEquals(Duration.ofMillis(40_000 + 2_950), result.firstAudio)
    }

    @Test
    fun `doesn't talk over a long notice`() = runTest {
        val h = Harness(this, serverDelay = 2_000, announceDelay = 8_000)
        val result = h.turn.run(Trigger.PHONE_BUTTON, tapped, h.mic)

        assertEquals(Outcome.ANSWERED, result.outcome)
        assertEquals(listOf("announce", "announced", "open"), h.events.take(3))
    }

    @Test
    fun `server that never wakes ends the turn`() = runTest {
        val h = Harness(this, serverDelay = Long.MAX_VALUE)
        val result = h.turn.run(Trigger.PHONE_BUTTON, tapped, h.mic)

        assertEquals(Outcome.BACKEND_UNAVAILABLE, result.outcome)
        assertEquals("backend not ready after 90 s", result.error)
        assertEquals(Duration.ofSeconds(90), result.wake)
        assertTrue(h.stt.recordings.isEmpty())
    }

    @Test
    fun `server errors end the turn`() = runTest {
        val h = Harness(this, serverError = ServiceException("HTTP 401"))
        val result = h.turn.run(Trigger.PHONE_BUTTON, tapped, h.mic)

        assertEquals(Outcome.BACKEND_UNAVAILABLE, result.outcome)
        assertEquals("backend: HTTP 401", result.error)
    }

    @Test
    fun `silence ends the turn without asking the server`() = runTest {
        val h = Harness(this, loudFrames = 0, quietLevel = 50, serverDelay = 40_000)
        val result = h.turn.run(Trigger.PHONE_BUTTON, tapped, h.mic)

        assertEquals(Outcome.NO_SPEECH, result.outcome)
        assertEquals(Duration.ofSeconds(6), result.recorded)
        assertTrue(h.stt.recordings.isEmpty())
        assertFalse("the wake-up request doesn't outlive the turn", h.server.completed)
        assertTrue(testScheduler.currentTime < 40_000)
        assertTrue(h.announcer.said.isEmpty())
    }

    @Test
    fun `zeros from the microphone mean Android silenced it`() = runTest {
        val h = Harness(this, loudFrames = 0, quietLevel = 0)
        val result = h.turn.run(Trigger.PHONE_BUTTON, tapped, h.mic)

        assertEquals(Outcome.SILENCED, result.outcome)
    }

    @Test
    fun `microphone that can't open ends the turn`() = runTest {
        val h = Harness(this)
        h.mic.openError = MicrophoneUnavailableException("no microphone permission")
        val result = h.turn.run(Trigger.PHONE_BUTTON, tapped, h.mic)

        assertEquals(Outcome.MIC_FAILED, result.outcome)
        assertEquals("no microphone permission", result.error)
        assertNull(result.firstSampleLatency)
    }

    @Test
    fun `microphone read error ends the turn`() = runTest {
        val h = Harness(this)
        h.mic.readError = -3
        val result = h.turn.run(Trigger.PHONE_BUTTON, tapped, h.mic)

        assertEquals(Outcome.MIC_FAILED, result.outcome)
        assertEquals("read failed with code -3", result.error)
    }

    @Test
    fun `nothing understood is no speech`() = runTest {
        val h = Harness(this)
        h.stt.result = null
        val result = h.turn.run(Trigger.PHONE_BUTTON, tapped, h.mic)

        assertEquals(Outcome.NO_SPEECH, result.outcome)
        assertEquals("nothing understood", result.error)
        assertTrue(h.events.isEmpty())
    }

    @Test
    fun `stage failures and timeouts name the stage`() {
        class Case(val name: String, val setUp: (Harness) -> Unit, val outcome: Outcome, val error: String)
        val cases = listOf(
            Case("stt error", { it.stt.error = ServiceException("HTTP 502") }, Outcome.STT_FAILED, "speech-to-text: HTTP 502"),
            Case("stt timeout", { it.stt.delayMs = 31_000 }, Outcome.STT_FAILED, "speech-to-text timed out after 30 s"),
            Case("model error mid-answer", { it.chat.failAfter = 2 }, Outcome.LLM_FAILED, "model: stream broke"),
            Case("model timeout", { it.chat.pieceDelayMs = 70_000 }, Outcome.LLM_FAILED, "model timed out after 120 s"),
            Case("empty answer", { it.chat.pieces = listOf("  ") }, Outcome.LLM_FAILED, "model: empty answer"),
            Case("tts error", { it.tts.error = ServiceException("HTTP 400") }, Outcome.TTS_FAILED, "text-to-speech: HTTP 400"),
            Case("tts timeout", { it.tts.delayMs = 31_000 }, Outcome.TTS_FAILED, "text-to-speech timed out after 30 s"),
            Case("no audio focus", { it.player.openError = AudioOutputException("audio focus denied") }, Outcome.PLAYBACK_FAILED, "open the audio output: audio focus denied"),
            Case("write fails", { it.player.playError = AudioOutputException("write failed") }, Outcome.PLAYBACK_FAILED, "play: write failed"),
        )
        for (case in cases) {
            runTest {
                val h = Harness(this)
                case.setUp(h)
                val result = h.turn.run(Trigger.PHONE_BUTTON, tapped, h.mic)
                assertEquals(case.name, case.outcome, result.outcome)
                assertEquals(case.name, case.error, result.error)
                assertEquals(case.name, TurnStatus.IDLE, h.turn.status.value)
                assertFalse(case.name, h.player.open)
            }
        }
    }

    @Test
    fun `one turn at a time`() = runTest {
        val h = Harness(this, serverDelay = 5_000)
        val first = async { h.turn.run(Trigger.PHONE_BUTTON, tapped, h.mic) }
        runCurrent()
        val second = h.turn.run(Trigger.PHONE_BUTTON, tapped, h.mic)

        assertEquals(Outcome.BUSY, second.outcome)
        assertEquals(Outcome.ANSWERED, first.await().outcome)
        assertEquals(listOf(Outcome.ANSWERED, Outcome.BUSY), h.log.recent().map { it.outcome })
        // After the first ended, the next one runs.
        assertEquals(Outcome.ANSWERED, h.turn.run(Trigger.PHONE_BUTTON, tapped, h.mic).outcome)
    }

    @Test
    fun `measures from the tap`() = runTest {
        val h = Harness(this)
        delay(250)
        val result = h.turn.run(Trigger.PHONE_BUTTON, tapped, h.mic)

        assertEquals(Duration.ofMillis(250), result.startLatency)
        assertTrue(result.total >= Duration.ofMillis(250 + 2_950))
        assertTrue(result.summary().contains("start +250 ms"))
        assertFalse("never logs what was said", result.summary().contains("Zugspitze"))
    }

    private class Harness(
        scope: TestScope,
        serverDelay: Long = 0,
        serverError: ServiceException? = null,
        loudFrames: Int = 10,
        quietLevel: Int = 100,
        announceDelay: Long = 2_000,
    ) {
        val events = mutableListOf<String>()
        val mic = FakeMicrophone(loudFrames, quietLevel)
        val server = FakeServer(serverDelay, serverError)
        val stt = FakeSpeechToText()
        val chat = FakeChatModel()
        val tts = FakeTextToSpeech()
        val player = FakePlayer(events)
        val announcer = FakeAnnouncer(events, announceDelay)
        val log = newInMemoryTurnLog(10)
        val turn = newVoiceTurn(
            VoicePorts(
                backend = server,
                speechToText = stt,
                chatModel = chat,
                textToSpeech = tts,
                player = player,
                announcer = announcer,
                lockState = { true },
                log = log,
                clock = { Instant.ofEpochMilli(scope.testScheduler.currentTime) },
            ),
            TurnSettings(endpointing = Endpointing(noiseMargin = 1.0)),
            io = EmptyCoroutineContext,
        )
    }

    /** Speaks [loudFrames] frames of 100 ms, then stays at [quietLevel]. */
    private class FakeMicrophone(private val loudFrames: Int, private val quietLevel: Int) : Microphone {
        override val name = "fake"
        override val sampleRate = SampleRate.of(16_000)
        var openError: MicrophoneUnavailableException? = null
        var readError: Int? = null

        override fun open(): MicrophoneStream {
            openError?.let { throw it }
            var frames = 0
            return object : MicrophoneStream {
                override fun read(buffer: ShortArray): Int {
                    readError?.let { return it }
                    val level = if (frames++ < loudFrames) LOUD else quietLevel
                    // Alternate signs, so the RMS equals the level.
                    for (i in buffer.indices) buffer[i] = (if (i % 2 == 0) level else -level).toShort()
                    return buffer.size
                }

                override fun close() = Unit
            }
        }
    }

    private class FakeServer(private val delayMs: Long, private val error: ServiceException?) : Backend {
        var completed = false

        override suspend fun prepare() {
            if (delayMs == Long.MAX_VALUE) awaitCancellation()
            delay(delayMs)
            completed = true
            error?.let { throw it }
        }
    }

    private class FakeSpeechToText : SpeechToText {
        val recordings = mutableListOf<AudioClip>()
        val languages = mutableListOf<Language>()
        var result: Transcript? = Transcript.parse("Wie hoch ist die Zugspitze?")
        var error: ServiceException? = null
        var delayMs = 2_000L

        override suspend fun transcribe(recording: AudioClip, language: Language): Transcript? {
            recordings += recording
            languages += language
            delay(delayMs)
            error?.let { throw it }
            return result
        }
    }

    /** Streams [pieces], one every [pieceDelayMs]. */
    private class FakeChatModel : ChatModel {
        var pieces = listOf("Knapp ", "dreitausend ", "Meter. ", "Genau ", "2962", ".")
        var pieceDelayMs = 150L
        var failAfter: Int? = null
        var instructions: String? = null
        var warmedUp = false

        override suspend fun prepare() {
            warmedUp = true
        }

        override fun answer(instructions: String, question: Transcript): Flow<String> = flow {
            this@FakeChatModel.instructions = instructions
            for ((i, piece) in pieces.withIndex()) {
                if (i == failAfter) throw ServiceException("stream broke")
                delay(pieceDelayMs)
                emit(piece)
            }
        }
    }

    private class FakeTextToSpeech : TextToSpeech {
        val spoken = mutableListOf<String>()
        var error: ServiceException? = null
        var delayMs = 500L

        override suspend fun synthesize(sentence: Sentence): AudioClip {
            delay(delayMs)
            error?.let { throw it }
            spoken += sentence.text
            return AudioClip(SampleRate.of(22_050), ShortArray(2))
        }
    }

    private class FakePlayer(private val events: MutableList<String>) : AudioPlayer {
        var openError: AudioOutputException? = null
        var playError: AudioOutputException? = null
        var open = false

        override fun open(): Playback {
            openError?.let { throw it }
            events += "open"
            open = true
            return object : Playback {
                override suspend fun play(clip: AudioClip) {
                    playError?.let { throw it }
                    events += "play ${clip.sampleCount}"
                }

                override suspend fun drain() {
                    events += "drain"
                }

                override fun close() {
                    events += "close"
                    open = false
                }
            }
        }
    }

    private class FakeAnnouncer(private val events: MutableList<String>, private val delayMs: Long) : Announcer {
        val said = mutableListOf<Cue>()

        override suspend fun announce(cue: Cue) {
            said += cue
            events += "announce"
            delay(delayMs)
            events += "announced"
        }
    }

    private companion object {
        const val LOUD = 3_000
    }
}
