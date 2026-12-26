package de.subpath.jayantic.call

import java.time.Duration
import java.time.Instant

/** Test frames: 20 ms at 16 kHz. */
internal object Frames {
    const val SIZE = 320
    val LOUD = ShortArray(SIZE) { if (it % 2 == 0) 8_000 else -8_000 }
    val QUIET = ShortArray(SIZE)

    fun loud(n: Int) = List(n) { LOUD }

    fun quiet(n: Int) = List(n) { QUIET }
}

internal val T0: Instant = Instant.ofEpochMilli(1_000_000)

internal fun at(ms: Long): Instant = T0.plus(Duration.ofMillis(ms))

internal fun turn(n: Long) = TurnId.of(n)

internal fun session(text: String = "0123456789abcdef") = SessionId.parse(text)!!

internal fun ready(resumed: Boolean = false, id: String = "0123456789abcdef") = ServerEvent.Ready(
    session(id), resumed, null, 22_050, Duration.ofMinutes(30), Duration.ofSeconds(60),
)
