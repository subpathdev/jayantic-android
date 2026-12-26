package de.subpath.jayantic.device

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class CarCallMicrophoneTest {
    @Test
    fun `16-bit little-endian PCM becomes samples, signed`() {
        val bytes = byteArrayOf(0x01, 0x00, 0xff.toByte(), 0xff.toByte(), 0x00, 0x80.toByte(), 0xff.toByte(), 0x7f)
        val out = ShortArray(4)
        assertEquals(4, pcm16le(bytes, bytes.size, out))
        assertArrayEquals(shortArrayOf(1, -1, Short.MIN_VALUE, Short.MAX_VALUE), out)
    }

    @Test
    fun `a half sample at the end is left out`() {
        val out = ShortArray(2)
        assertEquals(1, pcm16le(byteArrayOf(0x02, 0x00, 0x05), 3, out))
        assertEquals(2.toShort(), out[0])
    }
}
