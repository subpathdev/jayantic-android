package de.subpath.jayantic.remote

import de.subpath.jayantic.call.EndReason
import de.subpath.jayantic.call.ServerEvent
import de.subpath.jayantic.call.ServiceErrorCode
import okio.ByteString.Companion.toByteString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CallWireTest {
    @Test
    fun `server messages decode`() {
        assertEquals(58, (decodeEvent("""{"type":"token.expiring","in_s":58}""") as ServerEvent.TokenExpiring).inSeconds)
        assertTrue(decodeEvent("""{"type":"token.ok"}""") is ServerEvent.TokenOk)
        val e = decodeEvent("""{"type":"error","code":"token_invalid","message":"x","fatal":false}""") as ServerEvent.Failure
        assertEquals(ServiceErrorCode.TOKEN_INVALID, e.code)
        assertEquals(EndReason.MAX_DURATION, (decodeEvent("""{"type":"bye","reason":"max_duration"}""") as ServerEvent.Bye).reason)
        assertEquals("Hallo", (decodeEvent("""{"type":"transcript.final","turn_id":4,"text":"Hallo"}""") as ServerEvent.Transcript).text)
    }

    @Test
    fun `unknown, malformed and incomplete messages are ignored`() {
        assertNull(decodeEvent("""{"type":"tool.call"}"""))
        assertNull(decodeEvent("not json"))
        assertNull(decodeEvent("""{"type":"transcript.final","turn_id":0,"text":"x"}"""))
        assertNull(decodeEvent("""{"type":"ready","resumed":false}"""))
        assertNull(decodeEvent("""{"type":"audio.start","turn_id":1,"sentence":0}"""))
    }

    @Test
    fun `binary speech needs the right kind, a turn and whole samples`() {
        assertNull(decodeAudio(byteArrayOf(1, 0, 0, 0, 1, 0, 0, 1, 0).toByteString()))
        assertNull(decodeAudio(byteArrayOf(2, 0, 0, 0, 0, 0, 0, 1, 0).toByteString()))
        assertNull(decodeAudio(byteArrayOf(2, 0, 0, 0, 1, 0, 0, 1).toByteString()))
        assertNull(decodeAudio(byteArrayOf(2, 0, 0).toByteString()))
        assertEquals(1, decodeAudio(byteArrayOf(2, 0, 0, 1, 0, 0, 0, 7, 0).toByteString())!!.samples.size)
    }
}
