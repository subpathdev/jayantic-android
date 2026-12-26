package de.subpath.jayantic.remote

import de.subpath.jayantic.voice.AudioClip
import de.subpath.jayantic.voice.SampleRate
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** The WAV container (RIFF, 16-bit PCM, mono), as speech-to-text takes it and text-to-speech returns it. */
internal object Wav {
    private const val HEADER = 44
    private const val PCM = 1
    private const val BITS = 16

    fun encode(clip: AudioClip): ByteArray {
        val samples = clip.samples()
        val data = samples.size * 2
        val buf = ByteBuffer.allocate(HEADER + data).order(ByteOrder.LITTLE_ENDIAN)
        buf.put("RIFF".toByteArray()).putInt(HEADER - 8 + data).put("WAVE".toByteArray())
        buf.put("fmt ".toByteArray()).putInt(16).putShort(PCM.toShort()).putShort(1)
        buf.putInt(clip.sampleRate.hz).putInt(clip.sampleRate.hz * 2).putShort(2).putShort(BITS.toShort())
        buf.put("data".toByteArray()).putInt(data)
        for (s in samples) buf.putShort(s)
        return buf.array()
    }

    /** Reads 16-bit mono PCM. Throws [IllegalArgumentException] for anything else or a broken file. */
    fun decode(bytes: ByteArray): AudioClip {
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        require(bytes.size >= 12 && tag(buf, 0) == "RIFF" && tag(buf, 8) == "WAVE") { "not a WAV file" }
        var pos = 12
        var rate: SampleRate? = null
        while (pos + 8 <= bytes.size) {
            val id = tag(buf, pos)
            val size = buf.getInt(pos + 4).toLong() and 0xffffffffL
            val body = pos + 8
            when (id) {
                "fmt " -> {
                    require(size >= 16 && body + 16 <= bytes.size) { "short fmt chunk" }
                    val format = buf.getShort(body).toInt()
                    val channels = buf.getShort(body + 2).toInt()
                    val bits = buf.getShort(body + 14).toInt()
                    require(format == PCM && channels == 1 && bits == BITS) {
                        "need 16-bit mono PCM, got format $format, $channels channels, $bits bits"
                    }
                    rate = SampleRate.of(buf.getInt(body + 4))
                }
                "data" -> {
                    val r = requireNotNull(rate) { "data before fmt" }
                    // Streamed WAVs may give a size past the end (0xFFFFFFFF); take what is there.
                    val length = minOf(size, (bytes.size - body).toLong()).toInt() / 2
                    val samples = ShortArray(length) { buf.getShort(body + 2 * it) }
                    return AudioClip(r, samples)
                }
            }
            if (size > bytes.size) break
            pos = body + size.toInt() + (size.toInt() and 1)
        }
        throw IllegalArgumentException("no data chunk")
    }

    private fun tag(buf: ByteBuffer, at: Int): String =
        String(ByteArray(4) { buf.get(at + it) }, Charsets.US_ASCII)
}
