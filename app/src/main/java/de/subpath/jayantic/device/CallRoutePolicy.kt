package de.subpath.jayantic.device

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
