package de.subpath.jayantic.device

import android.media.AudioAttributes
import android.media.AudioManager
import de.subpath.jayantic.call.CallLog
import de.subpath.jayantic.call.Route

/** The kinds of audio device the route policy tells apart; [CallEnvironment] maps Android's types to them. */
internal enum class DeviceKind(val route: Route) {
    BLUETOOTH(Route.HEADSET),
    WIRED_HEADSET(Route.HEADSET),
    EARPIECE(Route.EARPIECE),
    SPEAKER(Route.SPEAKERPHONE),
    OTHER(Route.DEFAULT),
}

/**
 * How a call takes the audio of the phone or of the car: the audio mode, the device and the
 * attributes of the audio focus. One implementation per place; [AndroidCallEnvironment] does the
 * rest (focus, phone calls, network) the same for both.
 */
internal interface CallRouting {
    /** What the call's audio focus request says the sound is. */
    val focusAttributes: AudioAttributes

    /** Takes the audio and returns where it goes. */
    fun enter(audio: AudioManager, log: CallLog): Route

    /** Looks again after a device came or went; returns where the audio goes now. */
    fun refresh(audio: AudioManager, log: CallLog): Route

    /** Gives back what [enter] changed. */
    fun leave(audio: AudioManager)
}

/**
 * Picks the communication device: a Bluetooth headset first, then a wired headset or USB
 * headphones, else the loudspeaker (the earpiece would be inaudible at arm's length; echo
 * cancellation copes with the speaker). Returns the index in [available], or null if none fits.
 */
internal fun chooseCommunicationDevice(available: List<DeviceKind>): Int? {
    for (kind in listOf(DeviceKind.BLUETOOTH, DeviceKind.WIRED_HEADSET, DeviceKind.SPEAKER, DeviceKind.EARPIECE)) {
        val i = available.indexOf(kind)
        if (i >= 0) return i
    }
    return null
}

/**
 * The car: Android Auto routes assistant audio to the car's speakers and the car microphone is
 * read through the car app library, so the phone's audio mode and communication device stay
 * untouched (they would pull the sound out of the car onto the phone's speaker or a headset).
 */
internal class CarRouting : CallRouting {
    override val focusAttributes: AudioAttributes = CAR_SPEECH

    override fun enter(audio: AudioManager, log: CallLog): Route = Route.CAR

    override fun refresh(audio: AudioManager, log: CallLog): Route = Route.CAR

    override fun leave(audio: AudioManager) = Unit
}
