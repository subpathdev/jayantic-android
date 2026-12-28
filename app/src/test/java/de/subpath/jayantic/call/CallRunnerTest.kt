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
    private class Rig(scope: TestScope) {
        val environments = mutableListOf<CallEnvironment>()
        val calls = mutableListOf<RecordingCall>()
        val runner = newCallRunner(
            { environment ->
                environments += environment
                RecordingCall().also { calls += it }
            },
            scope.backgroundScope,
        )
    }

    @Test
    fun `a call gets the environment it was started in, and only one runs at a time`() = runTest {
        val r = Rig(this)
        assertNotNull(r.runner.start(none) {})
        runCurrent()
        assertNull(r.runner.start(NoAudio()) {})
        assertSame(none, r.environments.single())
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

        runner.start(none) {}
        runCurrent()
        assertFalse(ran)

        released.complete(Unit)
        runCurrent()
        assertTrue(ran)
    }

    @Test
    fun `hang up and interrupt reach the running call`() = runTest {
        val r = Rig(this)
        assertNotNull(r.runner.start(none) {})
        runCurrent()
        r.runner.interrupt()
        r.runner.hangUp()
        assertEquals(1, r.calls.single().interrupted)
        assertEquals(1, r.calls.single().hungUp)
    }
}
