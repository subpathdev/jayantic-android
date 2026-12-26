package de.subpath.jayantic

import android.app.Application
import android.content.Context
import android.util.Log
import de.subpath.jayantic.device.newAudioTrackPlayer
import de.subpath.jayantic.device.newKeyguardLockState
import de.subpath.jayantic.device.newSpeechAnnouncer
import de.subpath.jayantic.remote.AccessToken
import de.subpath.jayantic.remote.GatewayConfig
import de.subpath.jayantic.remote.HomeGateway
import de.subpath.jayantic.remote.newGatewayHttpClient
import de.subpath.jayantic.remote.newHomeGateway
import de.subpath.jayantic.remote.newStaticTokenSource
import de.subpath.jayantic.remote.newUnconfiguredGateway
import de.subpath.jayantic.voice.Clock
import de.subpath.jayantic.voice.ObservableTurnLog
import de.subpath.jayantic.voice.TurnSettings
import de.subpath.jayantic.voice.VoicePorts
import de.subpath.jayantic.voice.TurnRunner
import de.subpath.jayantic.voice.VoiceTurn
import de.subpath.jayantic.voice.newInMemoryTurnLog
import de.subpath.jayantic.voice.newTurnRunner
import de.subpath.jayantic.voice.newVoiceTurn
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import java.time.Instant

/** Logcat tag for turn results: `adb logcat -s JayanticVoice`. */
const val LOG_TAG = "JayanticVoice"

/** Wires the parts once per process. Transports get them through [Context.parts]. */
class JayanticApp : Application() {
    lateinit var parts: Parts
        private set

    override fun onCreate() {
        super.onCreate()
        val log = newInMemoryTurnLog(capacity = 20)
        val gateway = gateway()
        val turn = newVoiceTurn(
            VoicePorts(
                backend = gateway.backend,
                speechToText = gateway.speechToText,
                chatModel = gateway.chatModel,
                textToSpeech = gateway.textToSpeech,
                player = newAudioTrackPlayer(this),
                announcer = newSpeechAnnouncer(this),
                lockState = newKeyguardLockState(this),
                log = log,
                clock = Clock { Instant.now() },
            ),
            TurnSettings(),
            io = Dispatchers.IO,
        )
        // Turns outlive any screen: they run on the application's scope.
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        parts = Parts(log = log, turn = turn, runner = newTurnRunner(turn, scope))
    }

    /** The gateway from local.properties (BuildConfig), or one that says what is missing. */
    private fun gateway(): HomeGateway {
        val config = try {
            GatewayConfig.parse(BuildConfig.GATEWAY_URL)
        } catch (e: IllegalArgumentException) {
            Log.e(LOG_TAG, "gateway config is invalid: ${e.message}")
            return newUnconfiguredGateway("invalid gateway config: ${e.message}")
        }
        if (config == null || BuildConfig.GATEWAY_API_KEY.isBlank()) {
            Log.w(LOG_TAG, "gateway not configured: set jayantic.gatewayUrl and jayantic.apiKey in local.properties")
            return newUnconfiguredGateway("not configured")
        }
        // Bootstrap until ADR-0030's login: the static key from local.properties.
        val token = try {
            AccessToken.parse(BuildConfig.GATEWAY_API_KEY.trim())
        } catch (e: IllegalArgumentException) {
            Log.e(LOG_TAG, "API key is invalid: ${e.message}")
            return newUnconfiguredGateway("invalid API key")
        }
        return newHomeGateway(config, newStaticTokenSource(token), newGatewayHttpClient())
    }
}

/** What the phone screen, the service and the car screen share. Plain holder, no rules. */
class Parts(
    val log: ObservableTurnLog,
    val turn: VoiceTurn,
    val runner: TurnRunner,
)

val Context.parts: Parts
    get() = (applicationContext as JayanticApp).parts
