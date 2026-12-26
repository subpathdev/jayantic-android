package de.subpath.jayantic.remote

import de.subpath.jayantic.voice.AudioClip
import de.subpath.jayantic.voice.SampleRate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class WavTest {
    @Test
    fun `round trip keeps rate and samples`() {
        val clip = AudioClip(SampleRate.of(16_000), shortArrayOf(0, 1, -1, Short.MAX_VALUE, Short.MIN_VALUE))
        val bytes = Wav.encode(clip)
        assertEquals(44 + 10, bytes.size)
        val back = Wav.decode(bytes)
        assertEquals(clip.sampleRate, back.sampleRate)
        assertEquals(clip.samples().toList(), back.samples().toList())
    }

    @Test
    fun `skips unknown chunks and takes a streamed data size`() {
        val buf = ByteBuffer.allocate(12 + 8 + 16 + 8 + 4 + 8 + 4).order(ByteOrder.LITTLE_ENDIAN)
        buf.put("RIFF".toByteArray()).putInt(-1).put("WAVE".toByteArray())
        buf.put("fmt ".toByteArray()).putInt(16).putShort(1).putShort(1).putInt(22_050).putInt(44_100).putShort(2).putShort(16)
        buf.put("LIST".toByteArray()).putInt(4).put("INFO".toByteArray())
        buf.put("data".toByteArray()).putInt(-1).putShort(7).putShort(-7)
        val clip = Wav.decode(buf.array())
        assertEquals(SampleRate.of(22_050), clip.sampleRate)
        assertEquals(listOf<Short>(7, -7), clip.samples().toList())
    }

    @Test
    fun `rejects what it can't play`() {
        val stereo = Wav.encode(AudioClip(SampleRate.of(16_000), ShortArray(4))).also {
            ByteBuffer.wrap(it).order(ByteOrder.LITTLE_ENDIAN).putShort(22, 2)
        }
        val e = assertThrows(IllegalArgumentException::class.java) { Wav.decode(stereo) }
        assertEquals("need 16-bit mono PCM, got format 1, 2 channels, 16 bits", e.message)
        assertThrows(IllegalArgumentException::class.java) { Wav.decode(ByteArray(3)) }
        assertThrows(IllegalArgumentException::class.java) { Wav.decode(Wav.encode(AudioClip(SampleRate.of(16_000), ShortArray(0))).copyOf(36)) }
    }
}
