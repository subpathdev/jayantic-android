package de.subpath.jayantic.device

import de.subpath.jayantic.call.TurnId
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Duration

class PlaybackLedgerTest {
    private val rate = 22_050
    private val one = TurnId.of(1)
    private val two = TurnId.of(2)

    private fun frames(ms: Int) = rate * ms / 1000

    private fun ledger() = PlaybackLedger().also { it.newTrack(rate) }

    @Test
    fun `played is what the head has passed, capped at what was written`() {
        val l = ledger()
        l.onWrite(one, frames(1_000))
        assertEquals(Duration.ofMillis(500), l.played(one, frames(500).toLong()))
        assertEquals(Duration.ofMillis(1_000), l.played(one, frames(5_000).toLong()))
        assertEquals(Duration.ZERO, l.played(one, 0))
    }

    @Test
    fun `a turn starts counting at its own first frame`() {
        val l = ledger()
        l.onWrite(one, frames(400)) // the old answer's tail is still queued
        l.onWrite(two, frames(1_000))
        // the head is 700 ms in: the tail is done, 300 ms of turn two have played
        assertEquals(Duration.ofMillis(300), l.played(two, frames(700).toLong()))
        assertEquals(Duration.ofMillis(400), l.played(one, frames(700).toLong()))
    }

    @Test
    fun `frames of one turn written in pieces add up`() {
        val l = ledger()
        repeat(10) { l.onWrite(one, frames(100)) }
        assertEquals(Duration.ofMillis(600), l.played(one, frames(600).toLong()))
    }

    @Test
    fun `pending is what is queued and not yet played`() {
        val l = ledger()
        l.onWrite(one, frames(1_000))
        assertEquals(frames(1_000).toLong(), l.pending(0))
        assertEquals(frames(600).toLong(), l.pending(frames(400).toLong()))
        assertEquals(0, l.pending(frames(2_000).toLong()))
    }

    @Test
    fun `stop reports the newest turn and forgets everything`() {
        val l = ledger()
        l.onWrite(one, frames(1_000))
        l.onWrite(two, frames(2_000))
        assertEquals(Duration.ofMillis(900), l.stop(frames(1_900).toLong()))
        assertEquals(0, l.pending(0))
        assertEquals(Duration.ZERO, l.stop(0))
    }

    @Test
    fun `a new track carries what the old one played in full`() {
        val l = ledger()
        l.onWrite(one, frames(500))
        l.newTrack(24_000)
        l.onWrite(one, 12_000) // 500 ms at 24 kHz
        assertEquals(Duration.ofMillis(750), l.played(one, 6_000))
    }
}
