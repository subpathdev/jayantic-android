package de.subpath.jayantic.car

import de.subpath.jayantic.call.CallState
import de.subpath.jayantic.call.CallStatus
import de.subpath.jayantic.call.EndReason
import de.subpath.jayantic.call.Notice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CarCallViewTest {
    private fun view(state: CallState, block: (CallStatus) -> CallStatus = { it }) = carCallView(block(CallStatus(state = state)))

    @Test
    fun `before and after a call the big button starts one`() {
        assertEquals(CarCallAction.START, view(CallState.IDLE).action)
        assertEquals(CarCallAction.START, view(CallState.ENDED) { it.copy(ended = EndReason.USER) }.action)
    }

    @Test
    fun `during a call the big button hangs up, whatever the call is doing`() {
        for (s in CallState.entries - listOf(CallState.IDLE, CallState.ENDED)) {
            assertEquals("$s", CarCallAction.HANG_UP, view(s).action)
        }
    }

    @Test
    fun `interrupt works only while the answer is spoken`() {
        for (s in CallState.entries) assertEquals("$s", s == CallState.SPEAKING, view(s).canInterrupt)
    }

    @Test
    fun `long words are cut for the car screen, short ones are kept`() {
        val long = "wort ".repeat(100)
        val v = view(CallState.SPEAKING) { it.copy(transcript = "Wie spät ist es?", reply = long) }
        assertEquals("Wie spät ist es?", v.transcript)
        assertEquals(CAR_REPLY_LIMIT, v.reply!!.length)
        assertTrue(v.reply!!.endsWith("…"))
    }

    @Test
    fun `notice and ending are passed on`() {
        val v = view(CallState.ENDED) { it.copy(notice = Notice.ANSWER_FAILED, ended = EndReason.CONNECTION_LOST) }
        assertEquals(Notice.ANSWER_FAILED, v.notice)
        assertEquals(EndReason.CONNECTION_LOST, v.ended)
        assertNull(view(CallState.LISTENING).transcript)
    }

    @Test
    fun `ellipsize keeps the limit exactly and trims blanks`() {
        assertEquals("abc", "  abc ".ellipsize(3))
        assertEquals("ab…", "abcd".ellipsize(3))
        assertFalse("abcdef".ellipsize(4).contains(" "))
    }
}
