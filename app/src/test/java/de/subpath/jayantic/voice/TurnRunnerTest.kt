package de.subpath.jayantic.voice

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Duration
import java.time.Instant

@OptIn(ExperimentalCoroutinesApi::class) // runCurrent
class TurnRunnerTest {
    private val at = Instant.ofEpochMilli(0)

    private val mic = object : Microphone {
        override val name = "fake"
        override val sampleRate = SampleRate.of(16_000)

        override fun open(): MicrophoneStream = error("not used")
    }

    /** A turn that ends when [finish] completes. */
    private inner class GatedTurn : VoiceTurn {
        val finish = CompletableDeferred<Unit>()
        var runs = 0

        override val status: StateFlow<TurnStatus> = MutableStateFlow(TurnStatus.IDLE)

        override suspend fun run(trigger: Trigger, requestedAt: Instant, microphone: Microphone): TurnResult {
            runs++
            finish.await()
            return result(trigger)
        }
    }

    @Test
    fun `no turn starts while the microphone is taken`() = runTest {
        val turn = GatedTurn()
        var taken = true
        val runner = newTurnRunner(turn, this, microphoneTaken = { taken })

        assertNull(runner.start(Trigger.PHONE_BUTTON, at, mic) {})
        runCurrent()
        assertEquals(0, turn.runs)

        taken = false
        assertNotNull(runner.start(Trigger.PHONE_BUTTON, at, mic) {})
        turn.finish.complete(Unit)
    }

    @Test
    fun `stop cancels the running turn without a result and allows the next`() = runTest {
        val turn = GatedTurn()
        val runner = newTurnRunner(turn, this)
        val results = mutableListOf<TurnResult>()
        val first = runner.start(Trigger.PHONE_BUTTON, at, mic) { results += it }!!
        runCurrent()

        runner.stop()

        assertTrue(first.isCancelled && first.isCompleted)
        assertTrue(results.isEmpty())
        assertNotNull(runner.start(Trigger.PHONE_BUTTON, at, mic) {})
        turn.finish.complete(Unit)
    }

    @Test
    fun `a second start while a turn runs is refused and leaves the first alone`() = runTest {
        val turn = GatedTurn()
        val runner = newTurnRunner(turn, this)
        val results = mutableListOf<TurnResult>()

        val first = runner.start(Trigger.PHONE_BUTTON, at, mic) { results += it }
        runCurrent()
        assertNotNull(first)
        assertNull(runner.start(Trigger.PHONE_BUTTON, at, mic) { results += it })
        runCurrent()
        assertTrue("the running turn is not cancelled", first!!.isActive)
        assertEquals(1, turn.runs)

        turn.finish.complete(Unit)
        runCurrent()
        assertEquals(listOf(Trigger.PHONE_BUTTON), results.map { it.trigger })
    }

    @Test
    fun `starts again once the turn ended`() = runTest {
        val turn = GatedTurn().also { it.finish.complete(Unit) }
        val runner = newTurnRunner(turn, this)

        runner.start(Trigger.PHONE_BUTTON, at, mic) {}
        runCurrent()
        assertNotNull(runner.start(Trigger.PHONE_BUTTON, at, mic) {})
        runCurrent()
        assertEquals(2, turn.runs)
    }

    @Test
    fun `cancelling the job gives no result`() = runTest {
        val turn = GatedTurn()
        val runner = newTurnRunner(turn, this)
        var called = false

        val job = runner.start(Trigger.PHONE_BUTTON, at, mic) { called = true }!!
        runCurrent()
        job.cancel()
        runCurrent()
        assertTrue(!called)
    }

    private fun result(trigger: Trigger) = TurnResult(
        trigger = trigger, microphone = "fake", outcome = Outcome.ANSWERED, lockedAtStart = false,
        requestedAt = at, startedAt = at, startLatency = Duration.ZERO, firstSampleLatency = null,
        recorded = Duration.ZERO, peak = 0.0, rms = 0.0, wake = null, speechToText = null,
        firstToken = null, answer = null, textToSpeech = null, firstAudio = null, total = Duration.ZERO,
        transcript = null, answerText = null, error = null,
    )
}
