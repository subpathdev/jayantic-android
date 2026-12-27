package de.subpath.jayantic

import android.app.Application
import android.content.Context
import android.util.Log
import de.subpath.jayantic.auth.Auth
import de.subpath.jayantic.auth.AuthClock
import de.subpath.jayantic.auth.AuthConfig
import de.subpath.jayantic.auth.AuthLog
import de.subpath.jayantic.auth.newAuth
import de.subpath.jayantic.call.Call
import de.subpath.jayantic.call.CallAudio
import de.subpath.jayantic.call.CallClock
import de.subpath.jayantic.call.CallLog
import de.subpath.jayantic.call.CallPorts
import de.subpath.jayantic.call.CallRunner
import de.subpath.jayantic.call.CallSettings
import de.subpath.jayantic.call.EndReason
import de.subpath.jayantic.call.newCall
import de.subpath.jayantic.call.newCallRunner
import de.subpath.jayantic.call.newFailedCall
import de.subpath.jayantic.device.CallUrlStore
import de.subpath.jayantic.device.newAudioTrackPlayer
import de.subpath.jayantic.device.newKeystoreLoginStore
import de.subpath.jayantic.phone.SignInActivity
import de.subpath.jayantic.remote.BrowserHandoff
import de.subpath.jayantic.remote.newAppAuthOidc
import de.subpath.jayantic.remote.newSessionTokenSource
import de.subpath.jayantic.remote.newStaticTokenSource
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.SharingStarted
import android.content.Intent
import de.subpath.jayantic.device.newCallEnvironment
import de.subpath.jayantic.device.newCallMicrophone
import de.subpath.jayantic.device.newCallSpeaker
import de.subpath.jayantic.device.newCallUrlStore
import de.subpath.jayantic.remote.CallConfig
import de.subpath.jayantic.remote.TokenSource
import de.subpath.jayantic.remote.newCallHttpClient
import de.subpath.jayantic.remote.newCallTokens
import de.subpath.jayantic.remote.newOkHttpCallTransport
import de.subpath.jayantic.device.newKeyguardLockState
import de.subpath.jayantic.device.newSpeechAnnouncer
import de.subpath.jayantic.remote.AccessToken
import de.subpath.jayantic.remote.GatewayConfig
import de.subpath.jayantic.remote.HomeGateway
import de.subpath.jayantic.remote.newGatewayHttpClient
import de.subpath.jayantic.remote.newHomeGateway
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
import kotlinx.coroutines.launch
import java.time.Instant

/** Logcat tag for turn results: `adb logcat -s JayanticVoice`. */
const val LOG_TAG = "JayanticVoice"

/** Logcat tag for the login (no tokens, ever): `adb logcat -s JayanticAuth`. */
const val AUTH_LOG_TAG = "JayanticAuth"

/** Logcat tag for calls: `adb logcat -s JayanticCall`. */
const val CALL_LOG_TAG = "JayanticCall"

/** Wires the parts once per process. Transports get them through [Context.parts]. */
class JayanticApp : Application() {
    lateinit var parts: Parts
        private set

    override fun onCreate() {
        super.onCreate()
        val log = newInMemoryTurnLog(capacity = 20)
        // Turns, calls and the login outlive any screen: they run on the application's scope.
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val authLog = AuthLog { Log.i(AUTH_LOG_TAG, it) }
        val clock = AuthClock { Instant.now() }
        val oidc = newAppAuthOidc(
            this, AuthConfig.jayantic(), clock, authLog,
            showSignIn = { startActivity(Intent(this, SignInActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) },
        )
        val auth = newAuth(oidc, newKeystoreLoginStore(this, authLog), clock, authLog)
        val devKey = devStaticKey()
        // Two credentials: the call service takes the login, the gateway behind Ask only API keys so
        // far. With the development key, Ask uses it also while signed in, and Call keeps the login.
        val callTokens = newSessionTokenSource(auth, devKey)
        val gateway = gateway(devKey?.let(::newStaticTokenSource) ?: newSessionTokenSource(auth))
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
        val callUrls = newCallUrlStore(this)
        // Ask and Call share the microphone: a call takes it from a running turn, and no turn
        // starts while a call runs.
        lateinit var calls: CallRunner
        val turns = newTurnRunner(turn, scope, microphoneTaken = { calls.status.value.active })
        calls = newCallRunner(
            { audio -> newCallNow(callTokens, callUrls, audio) },
            scope,
            takeMicrophone = turns::stop,
        )
        parts = Parts(
            log = log,
            turn = turn,
            runner = turns,
            call = calls,
            callUrls = callUrls,
            auth = auth,
            signInHandoff = oidc,
            scope = scope,
            ready = auth.state.map { Readiness.of(it, devKey != null) }
                .stateIn(scope, SharingStarted.Eagerly, Readiness.NONE),
        )
        if (BuildConfig.DEBUG) registerDebugRefresh(auth, scope)
    }

    /** Debug builds: `adb shell am broadcast -a de.subpath.jayantic.DEBUG_REFRESH` asks for a token (and so refreshes an old one). */
    private fun registerDebugRefresh(auth: Auth, scope: CoroutineScope) {
        val receiver = object : android.content.BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                scope.launch {
                    try {
                        auth.accessToken()
                        Log.i(AUTH_LOG_TAG, "debug: token requested, state=${auth.state.value}")
                    } catch (e: de.subpath.jayantic.auth.AuthException) {
                        Log.i(AUTH_LOG_TAG, "debug: no token: ${e.reason}")
                    }
                }
            }
        }
        registerReceiver(receiver, android.content.IntentFilter("de.subpath.jayantic.DEBUG_REFRESH"), Context.RECEIVER_EXPORTED)
    }

    private val callHttp by lazy { newCallHttpClient() }

    /**
     * A call to the service at the address chosen now (settings, else local.properties), with the
     * phone's own audio or, for a call started from the car, [audio].
     */
    private fun newCallNow(tokens: TokenSource, urls: CallUrlStore, audio: CallAudio?): Call {
        val config = try {
            CallConfig.parse(urls.saved() ?: BuildConfig.CALL_URL, allowCleartext = BuildConfig.DEBUG)
        } catch (e: IllegalArgumentException) {
            Log.e(CALL_LOG_TAG, "call URL is invalid: ${e.message}")
            null
        }
        if (config == null) {
            Log.w(CALL_LOG_TAG, "call not configured: set jayantic.callUrl in local.properties or in the call settings")
            return newFailedCall(EndReason.NOT_CONFIGURED)
        }
        Log.i(CALL_LOG_TAG, "call service: $config")
        val log = CallLog { Log.i(CALL_LOG_TAG, it) }
        return newCall(
            CallPorts(
                transport = newOkHttpCallTransport(config, callHttp),
                tokens = newCallTokens(tokens),
                microphone = audio?.microphone ?: newCallMicrophone(log),
                speaker = audio?.speaker ?: newCallSpeaker(),
                environment = audio?.environment ?: newCallEnvironment(this, log),
                clock = CallClock { Instant.now() },
                log = log,
            ),
            CallSettings(version = BuildConfig.VERSION_NAME),
        )
    }

    /**
     * The development key: the static key from local.properties, only in a debug build and
     * only with `jayantic.devStaticKey=true`. Release builds have neither (build.gradle.kts).
     */
    private fun devStaticKey(): AccessToken? {
        if (!BuildConfig.DEBUG || !BuildConfig.DEV_STATIC_KEY || BuildConfig.GATEWAY_API_KEY.isBlank()) return null
        return try {
            AccessToken.parse(BuildConfig.GATEWAY_API_KEY.trim())
        } catch (e: IllegalArgumentException) {
            Log.e(LOG_TAG, "API key is invalid: ${e.message}")
            null
        }
    }

    /** The gateway from local.properties (BuildConfig), or one that says what is missing. */
    private fun gateway(tokens: TokenSource): HomeGateway {
        val config = try {
            GatewayConfig.parse(BuildConfig.GATEWAY_URL)
        } catch (e: IllegalArgumentException) {
            Log.e(LOG_TAG, "gateway config is invalid: ${e.message}")
            return newUnconfiguredGateway("invalid gateway config: ${e.message}")
        }
        if (config == null) {
            Log.w(LOG_TAG, "gateway not configured: set jayantic.gatewayUrl in local.properties")
            return newUnconfiguredGateway("not configured")
        }
        return newHomeGateway(config, tokens, newGatewayHttpClient())
    }
}

/** What the phone screen, the service and the car screen share. Plain holder, no rules. */
class Parts(
    val log: ObservableTurnLog,
    val turn: VoiceTurn,
    val runner: TurnRunner,
    val call: CallRunner,
    val callUrls: CallUrlStore,
    val auth: Auth,
    val signInHandoff: BrowserHandoff,
    /** The application's scope, for work that must outlive a screen (sign-in). */
    val scope: CoroutineScope,
    /** Which of Ask and Call have a credential: the login or the development key. */
    val ready: StateFlow<Readiness>,
)

val Context.parts: Parts
    get() = (applicationContext as JayanticApp).parts
