package de.subpath.jayantic.device

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import androidx.core.net.toUri
import android.os.Handler
import android.os.Looper
import android.telecom.DisconnectCause
import androidx.core.telecom.CallAttributesCompat
import androidx.core.telecom.CallControlResult
import androidx.core.telecom.CallControlScope
import androidx.core.telecom.CallEndpointCompat
import androidx.core.telecom.CallException
import androidx.core.telecom.CallsManager
import androidx.core.telecom.util.ExperimentalAppActions
import de.subpath.jayantic.call.CallAudioException
import de.subpath.jayantic.call.CallEnvironment
import de.subpath.jayantic.call.CallLog
import de.subpath.jayantic.call.EnvironmentEvent
import de.subpath.jayantic.call.EnvironmentSession
import de.subpath.jayantic.call.Route
import de.subpath.jayantic.call.SystemCalls
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Calls as self-managed calls of Android's telecom (Jetpack Core-Telecom). Telecom takes the audio
 * focus, sets the audio mode and routes to the car, a headset or the speaker, and Android Auto
 * shows its in-call view. So the app never touches audio mode, focus or communication device.
 * [name] is what the in-call view and the car show.
 */
fun newTelecomCalls(context: Context, name: String, log: CallLog): SystemCalls =
    TelecomCalls(context.applicationContext, name, log)

private class TelecomCalls(private val context: Context, private val name: String, private val log: CallLog) : SystemCalls {
    private val manager by lazy {
        CallsManager(context).also { it.registerAppWithTelecom(CallsManager.CAPABILITY_BASELINE) }
    }

    // Call icons are experimental in core-telecom; without one the in-call views show only the name.
    @OptIn(ExperimentalAppActions::class)
    override suspend fun place(onHangUp: () -> Unit, inCall: suspend (CallEnvironment) -> Unit) {
        val events = Channel<EnvironmentEvent>(Channel.UNLIMITED)
        var entered = false
        val attributes = CallAttributesCompat(
            displayName = name,
            // Not dialled by anyone; .invalid never resolves.
            address = "sip:assistant@jayantic.invalid".toUri(),
            direction = CallAttributesCompat.DIRECTION_OUTGOING,
            callType = CallAttributesCompat.CALL_TYPE_AUDIO_CALL,
            // The car's hold button and an answered phone call pause this call instead of ending it.
            callCapabilities = CallAttributesCompat.SUPPORTS_SET_INACTIVE,
        )
        val icon = withContext(Dispatchers.IO) { callIconUri(context) }
        if (icon == null) log.line("telecom: no call icon")
        try {
            manager.addCallWithExtensions(
                attributes,
                onAnswer = {},
                onDisconnect = {
                    log.line("telecom: hung up (cause ${it.code})")
                    onHangUp()
                },
                onSetActive = { events.trySend(EnvironmentEvent.Resumed) },
                onSetInactive = { events.trySend(EnvironmentEvent.Held) },
            ) {
                // For in-call views outside the app (the car, a watch), next to the name.
                if (icon != null) addCallIconExtension(icon)
                onCall {
                    launch {
                        val environment = TelecomEnvironment(context, events)
                        val watching = launch { watch(environment, events) }
                        val active = setActive()
                        log.line("telecom: call added, active=${active is CallControlResult.Success}")
                        entered = true
                        try {
                            inCall(environment)
                        } finally {
                            watching.cancel()
                        }
                        disconnect(DisconnectCause(DisconnectCause.LOCAL))
                    }
                }
            }
        } catch (e: CallException) {
            if (!entered) throw CallAudioException("telecom refused the call (${e.code})", e)
            log.line("telecom: ${e.code}")
        } catch (e: SecurityException) {
            throw CallAudioException("telecom refused the call", e)
        } catch (e: UnsupportedOperationException) {
            throw CallAudioException("this device has no telecom", e)
        }
    }

    /** Passes on where the audio goes and whether the microphone is muted. */
    private suspend fun CallControlScope.watch(environment: TelecomEnvironment, events: Channel<EnvironmentEvent>) = coroutineScope {
        // Both collectors are children of the caller: the telecom call only returns once they are cancelled.
        launch {
            isMuted.distinctUntilChanged().collect { events.trySend(EnvironmentEvent.Muted(it)) }
        }
        var asked = false
        combine(currentCallEndpoint, availableEndpoints) { current, available -> current to available }
            .collect { (current, available) ->
                val kind = kindOf(current.type)
                // Endpoint names can carry a person's or a car's name: log the type only.
                log.line("telecom: endpoint $kind of ${available.map { kindOf(it.type) }}")
                if (!asked && preferSpeaker(kind, available.map { kindOf(it.type) })) {
                    asked = true
                    requestEndpointChange(available.first { kindOf(it.type) == EndpointKind.SPEAKER })
                } else if (kind.route != environment.route) {
                    environment.route = kind.route
                    events.trySend(EnvironmentEvent.RouteChanged(kind.route))
                }
            }
    }

    private fun kindOf(type: Int): EndpointKind = when (type) {
        CallEndpointCompat.TYPE_BLUETOOTH -> EndpointKind.BLUETOOTH
        CallEndpointCompat.TYPE_WIRED_HEADSET -> EndpointKind.WIRED_HEADSET
        CallEndpointCompat.TYPE_EARPIECE -> EndpointKind.EARPIECE
        CallEndpointCompat.TYPE_SPEAKER -> EndpointKind.SPEAKER
        else -> EndpointKind.OTHER
    }
}

/** One telecom call's audio state. Telecom reports most of it; the network is watched here. */
private class TelecomEnvironment(
    context: Context,
    private val incoming: Channel<EnvironmentEvent>,
) : CallEnvironment {
    private val connectivity = context.getSystemService(ConnectivityManager::class.java)

    @Volatile var route: Route = Route.DEFAULT

    override fun enter(): EnvironmentSession {
        var first = true
        val network = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                // The callback reports the current network at once; only later ones are a change.
                if (first) first = false else incoming.trySend(EnvironmentEvent.NetworkChanged)
            }
        }
        connectivity.registerDefaultNetworkCallback(network, Handler(Looper.getMainLooper()))
        return object : EnvironmentSession {
            override val route: Route get() = this@TelecomEnvironment.route
            override val events: Flow<EnvironmentEvent> = incoming.receiveAsFlow()
            override fun close() = connectivity.unregisterNetworkCallback(network)
        }
    }
}
