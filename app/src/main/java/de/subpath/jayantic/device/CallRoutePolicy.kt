package de.subpath.jayantic.device

import de.subpath.jayantic.call.Route

/** The kinds of call endpoint the route policy tells apart; [TelecomCalls] maps telecom's types to them. */
internal enum class EndpointKind(val route: Route) {
    BLUETOOTH(Route.HEADSET),
    WIRED_HEADSET(Route.HEADSET),
    EARPIECE(Route.EARPIECE),
    SPEAKER(Route.SPEAKERPHONE),
    OTHER(Route.DEFAULT),
}

/**
 * Telecom already prefers the car, a Bluetooth or a wired headset, but starts an audio call on the
 * earpiece without one, which is inaudible at arm's length. Only then is the loudspeaker asked for;
 * echo cancellation copes with it.
 */
internal fun preferSpeaker(current: EndpointKind, available: List<EndpointKind>): Boolean =
    current == EndpointKind.EARPIECE && EndpointKind.SPEAKER in available
