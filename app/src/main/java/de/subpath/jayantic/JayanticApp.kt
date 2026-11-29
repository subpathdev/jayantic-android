package de.subpath.jayantic

import android.app.Application
import android.content.Context
import de.subpath.jayantic.device.SAMPLE_RATE
import de.subpath.jayantic.device.newKeyguardLockState
import de.subpath.jayantic.voice.Clock
import de.subpath.jayantic.voice.ObservableSessionLog
import de.subpath.jayantic.voice.VoiceProbe
import de.subpath.jayantic.voice.newInMemorySessionLog
import de.subpath.jayantic.voice.newVoiceProbe
import java.time.Duration
import java.time.Instant

/** Logcat tag for session results: `adb logcat -s JayanticVoice`. */
const val LOG_TAG = "JayanticVoice"

/** Wires the parts once per process. Transports get them through [Context.parts]. */
class JayanticApp : Application() {
    lateinit var parts: Parts
        private set

    override fun onCreate() {
        super.onCreate()
        val log = newInMemorySessionLog(capacity = 20)
        parts = Parts(
            log = log,
            probe = newVoiceProbe(
                lockState = newKeyguardLockState(this),
                log = log,
                clock = Clock { Instant.now() },
                length = Duration.ofSeconds(5),
                sampleRate = SAMPLE_RATE,
            ),
        )
    }
}

/** What the phone screen, the service and the car screen share. Plain holder, no rules. */
class Parts(
    val log: ObservableSessionLog,
    val probe: VoiceProbe,
)

val Context.parts: Parts
    get() = (applicationContext as JayanticApp).parts
