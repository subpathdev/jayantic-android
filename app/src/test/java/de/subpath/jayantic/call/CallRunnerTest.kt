package de.subpath.jayantic.call

import de.subpath.jayantic.voice.Level
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

private class RecordingCall : Call {
    val finish = CompletableDeferred<EndReason>()
    var hungUp = 0
    var interrupted = 0
    private val state = MutableStateFlow(CallStatus(state = CallState.LISTENING))

    override val status: StateFlow<CallStatus> = state
    override val level: StateFlow<Level> = MutableStateFlow(Level.SILENCE)

    override suspend fun run(): EndReason = finish.await()

    override fun hangUp() {
        hungUp++
    }

    override fun interrupt() {
        interrupted++
    }
}

private class NoAudio : CallMicrophone, CallSpeaker, CallEnvironment {
    override fun open(): Nothing = throw CallAudioException("unused")

    override fun enter(): Nothing = throw CallAudioException("unused")
}

@OptIn(ExperimentalCoroutinesApi::class)
class CallRunnerTest {
    private val none = NoAudio()
    private val car = CallAudio(none, none, none)

    private class Rig(scope: TestScope) {
        val audios = mutableListOf<CallAudio?>()
        val calls = mutableListOf<RecordingCall>()
        val runner = newCallRunner(
            { audio ->
                audios += audio
                RecordingCall().also { calls += it }
            },
            scope.backgroundScope,
        )
    }

    @Test
    fun `a call uses the phone's audio unless the car set its own`() = runTest {
        val r = Rig(this)
        r.runner.start {}
        runCurrent()
        assertNull(r.audios.single())
    }

    @Test
    fun `the audio set for the next call is used once`() = runTest {
        val r = Rig(this)
        val car = car
        r.runner.useAudio(car)
        r.runner.start {}
        runCurrent()
        assertSame(car, r.audios.single())
        r.calls.single().finish.complete(EndReason.USER)
        runCurrent()
        r.runner.start {}
        runCurrent()
        assertNull(r.audios.last())
    }

    @Test
    fun `audio set while a call runs is dropped, not kept for the next call`() = runTest {
        val r = Rig(this)
        r.runner.start {}
        runCurrent()
        r.runner.useAudio(car)
        assertNull(r.runner.start {})
        r.calls.single().finish.complete(EndReason.USER)
        runCurrent()
        r.runner.start {}
        runCurrent()
        assertNull(r.audios.last())
    }

    @Test
    fun `a call runs only after the microphone was taken over`() = runTest {
        val released = CompletableDeferred<Unit>()
        var ran = false
        val runner = newCallRunner(
            {
                object : Call by RecordingCall() {
                    override suspend fun run(): EndReason {
                        ran = true
                        return EndReason.USER
                    }
                }
            },
            backgroundScope,
            takeMicrophone = { released.await() },
        )

        runner.start {}
        runCurrent()
        assertFalse(ran)

        released.complete(Unit)
        runCurrent()
        assertTrue(ran)
    }

    @Test
    fun `hang up and interrupt reach the running call`() = runTest {
        val r = Rig(this)
        assertNotNull(r.runner.start {})
        runCurrent()
        r.runner.interrupt()
        r.runner.hangUp()
        assertEquals(1, r.calls.single().interrupted)
        assertEquals(1, r.calls.single().hungUp)
    }
}
