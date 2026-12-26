package de.subpath.jayantic.device

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.Network
import android.os.Handler
import android.os.Looper
import de.subpath.jayantic.call.CallAudioException
import de.subpath.jayantic.call.CallEnvironment
import de.subpath.jayantic.call.CallLog
import de.subpath.jayantic.call.EnvironmentEvent
import de.subpath.jayantic.call.EnvironmentSession
import de.subpath.jayantic.call.Route
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import java.util.concurrent.Executor

/**
 * The phone's audio for a call: `MODE_IN_COMMUNICATION`, audio focus, a communication device
 * (a headset if there is one), and the events that matter while the call runs: focus changes, a
 * ringing or active phone call, headset plug and unplug, Bluetooth, and a change of network.
 * Leaving restores the mode and releases everything.
 */
fun newCallEnvironment(context: Context, log: CallLog): CallEnvironment =
    AndroidCallEnvironment(context.applicationContext, log) { PhoneRouting() }

/**
 * The audio state of a call in the car: audio focus as the assistant, phone calls and network
 * changes watched, but the phone's audio mode and communication device left alone (see [CarRouting]).
 */
fun newCarCallEnvironment(context: Context, log: CallLog): CallEnvironment =
    AndroidCallEnvironment(context.applicationContext, log) { CarRouting() }

private class AndroidCallEnvironment(
    private val context: Context,
    private val log: CallLog,
    private val routing: () -> CallRouting,
) : CallEnvironment {
    override fun enter(): EnvironmentSession = Session(context, log, routing())
}

private class Session(context: Context, private val log: CallLog, private val routing: CallRouting) : EnvironmentSession {
    private val audio = context.getSystemService(AudioManager::class.java)
    private val connectivity = context.getSystemService(ConnectivityManager::class.java)
    private val main = Handler(Looper.getMainLooper())
    private val mainExecutor = Executor { main.post(it) }
    private val shared = MutableSharedFlow<EnvironmentEvent>(extraBufferCapacity = EVENT_BUFFER)

    override val events: Flow<EnvironmentEvent> = shared
    override var route: Route = Route.DEFAULT
        private set

    private val focusRequest: AudioFocusRequest = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
        .setAudioAttributes(routing.focusAttributes)
        .setOnAudioFocusChangeListener({ change ->
            log.line("audio focus change $change")
            when (change) {
                AudioManager.AUDIOFOCUS_GAIN -> shared.tryEmit(EnvironmentEvent.FocusGained)
                AudioManager.AUDIOFOCUS_LOSS -> shared.tryEmit(EnvironmentEvent.FocusLost)
                AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> shared.tryEmit(EnvironmentEvent.FocusLostForNow)
                // ducking: another app plays quietly over us; nothing to do
            }
        }, main)
        .build()

    private val deviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) = devicesChanged()

        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>) = devicesChanged()
    }

    private val modeListener = AudioManager.OnModeChangedListener { mode ->
        log.line("audio mode $mode")
        when (mode) {
            AudioManager.MODE_RINGTONE -> shared.tryEmit(EnvironmentEvent.PhoneRinging)
            AudioManager.MODE_IN_CALL, AudioManager.MODE_CALL_SCREENING -> shared.tryEmit(EnvironmentEvent.PhoneCallActive)
        }
    }

    private var firstNetwork = true
    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            // The callback reports the current network at once; only later ones are a change.
            if (firstNetwork) firstNetwork = false else shared.tryEmit(EnvironmentEvent.NetworkChanged)
        }
    }

    init {
        if (audio.requestAudioFocus(focusRequest) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
            throw CallAudioException("audio focus denied")
        }
        route = routing.enter(audio, log)
        audio.registerAudioDeviceCallback(deviceCallback, main)
        audio.addOnModeChangedListener(mainExecutor, modeListener)
        connectivity.registerDefaultNetworkCallback(networkCallback, main)
        log.line("call audio: route=$route")
    }

    private fun devicesChanged() {
        val next = routing.refresh(audio, log)
        if (next != route) {
            route = next
            shared.tryEmit(EnvironmentEvent.RouteChanged(next))
        }
    }

    override fun close() {
        connectivity.unregisterNetworkCallback(networkCallback)
        audio.removeOnModeChangedListener(modeListener)
        audio.unregisterAudioDeviceCallback(deviceCallback)
        routing.leave(audio)
        audio.abandonAudioFocusRequest(focusRequest)
    }

    private companion object {
        const val EVENT_BUFFER = 32
    }
}

/**
 * The phone's own audio: `MODE_IN_COMMUNICATION` and a communication device chosen by
 * [chooseCommunicationDevice]. Leaving restores the mode.
 */
internal class PhoneRouting : CallRouting {
    private var previousMode = AudioManager.MODE_NORMAL

    override val focusAttributes: AudioAttributes = CALL_SPEECH

    override fun enter(audio: AudioManager, log: CallLog): Route {
        previousMode = audio.mode
        audio.mode = AudioManager.MODE_IN_COMMUNICATION
        log.line("call audio: mode=IN_COMMUNICATION")
        return selectDevice(audio, log)
    }

    override fun refresh(audio: AudioManager, log: CallLog): Route = selectDevice(audio, log)

    override fun leave(audio: AudioManager) {
        audio.clearCommunicationDevice()
        audio.mode = previousMode
    }

    /** Chooses and activates a communication device; never throws: without one the default is used. */
    private fun selectDevice(audio: AudioManager, log: CallLog): Route {
        val devices = audio.availableCommunicationDevices
        val index = chooseCommunicationDevice(devices.map { kindOf(it.type) })
        if (index == null) {
            log.line("no communication device available, using the system default")
            return Route.DEFAULT
        }
        val device = devices[index]
        val ok = try {
            audio.setCommunicationDevice(device)
        } catch (e: IllegalArgumentException) {
            false
        }
        log.line("communication device type ${device.type}: set=$ok (of ${devices.map { it.type }})")
        return if (ok) kindOf(device.type).route else Route.DEFAULT
    }

    private fun kindOf(type: Int): DeviceKind = when (type) {
        AudioDeviceInfo.TYPE_BLUETOOTH_SCO, AudioDeviceInfo.TYPE_BLE_HEADSET, AudioDeviceInfo.TYPE_HEARING_AID -> DeviceKind.BLUETOOTH
        AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_USB_HEADSET -> DeviceKind.WIRED_HEADSET
        AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> DeviceKind.SPEAKER
        AudioDeviceInfo.TYPE_BUILTIN_EARPIECE -> DeviceKind.EARPIECE
        else -> DeviceKind.OTHER
    }
}
