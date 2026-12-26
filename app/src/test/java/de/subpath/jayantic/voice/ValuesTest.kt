package de.subpath.jayantic.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import java.time.Duration

class ValuesTest {
    @Test
    fun `blank text is no transcript or sentence`() {
        assertNull(Transcript.parse(" \n"))
        assertNull(Sentence.parse(""))
        assertEquals("Hallo", Transcript.parse("  Hallo ")!!.text)
    }

    @Test
    fun `transcripts don't print what was said`() {
        assertEquals("Transcript(5 chars)", Transcript.parse("Hallo").toString())
    }

    @Test
    fun `sample rate must be plausible`() {
        assertThrows(IllegalArgumentException::class.java) { SampleRate.of(0) }
        assertEquals(22_050, SampleRate.of(22_050).hz)
    }

    @Test
    fun `audio clips keep their own copy`() {
        val samples = shortArrayOf(1, 2, 3)
        val clip = AudioClip(SampleRate.of(8_000), samples)
        samples[0] = 99
        clip.samples()[1] = 99
        assertEquals(listOf<Short>(1, 2, 3), clip.samples().toList())
        assertEquals(Duration.ZERO, clip.length)
        assertEquals(Duration.ofSeconds(1), AudioClip(SampleRate.of(8_000), ShortArray(8_000)).length)
    }
}
