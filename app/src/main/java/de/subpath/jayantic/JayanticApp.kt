package de.subpath.jayantic

import android.app.Application
import android.content.Context
import android.util.Log
import de.subpath.jayantic.auth.Auth
import de.subpath.jayantic.auth.AuthClock
import de.subpath.jayantic.auth.ProviderStore
import de.subpath.jayantic.auth.SwitchableAuth
import de.subpath.jayantic.device.newProviderStore
import de.subpath.jayantic.auth.AuthLog
import de.subpath.jayantic.auth.newAuth
import de.subpath.jayantic.call.Call
import de.subpath.jayantic.call.CallEnvironment
import de.subpath.jayantic.call.CallClock
import de.subpath.jayantic.call.CallLog
import de.subpath.jayantic.call.CallPorts
import de.subpath.jayantic.call.CallRunner
import de.subpath.jayantic.call.CallSettings
import de.subpath.jayantic.call.EndReason
import de.subpath.jayantic.call.SystemCalls
import de.subpath.jayantic.device.newTelecomCalls
import de.subpath.jayantic.call.newCall
import de.subpath.jayantic.call.newCallRunner
import de.subpath.jayantic.call.newFailedCall
import de.subpath.jayantic.device.UrlStore
import de.subpath.jayantic.device.newFileReportStore
import de.subpath.jayantic.report.ReportClock
import de.subpath.jayantic.report.Reports
import de.subpath.jayantic.report.newReports
import de.subpath.jayantic.device.newAudioTrackPlayer
import de.subpath.jayantic.device.newKeystoreLoginStore
import de.subpath.jayantic.phone.SignInActivity
import de.subpath.jayantic.remote.BrowserHandoff
import de.subpath.jayantic.remote.newAppAuthOidc
import de.subpath.jayantic.remote.newSessionTokenSource
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.SharingStarted
import android.content.Intent
import de.subpath.jayantic.device.newCallMicrophone
import de.subpath.jayantic.device.newCallSpeaker
import de.subpath.jayantic.device.newCallUrlStore
import de.subpath.jayantic.device.newGatewayUrlStore
import de.subpath.jayantic.remote.newSwitchingGateway
import de.subpath.jayantic.remote.CallConfig
import de.subpath.jayantic.remote.TokenSource
import de.subpath.jayantic.remote.newCallHttpClient
import de.subpath.jayantic.remote.newCallTokens
import de.subpath.jayantic.remote.newOkHttpCallTransport
import de.subpath.jayantic.device.newKeyguardLockState
import de.subpath.jayantic.device.newSpeechAnnouncer
import de.subpath.jayantic.remote.GatewayConfig
import de.subpath.jayantic.remote.HomeGateway
import de.subpath.jayantic.remote.newGatewayHttpClient
import de.subpath.jayantic.remote.newHomeGateway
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
        val providers = newProviderStore(this)
        val oidc = newAppAuthOidc(
            this, providers::load, clock, authLog,
            showSignIn = { startActivity(Intent(this, SignInActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) },
        )
        val auth = newAuth(oidc, newKeystoreLoginStore(this, authLog), clock, authLog)
        // Ask and Call both run on the person's own login (ADR-0034).
        val callTokens = newSessionTokenSource(auth)
        val gatewayUrls = newGatewayUrlStore(this)
        val gateway = gateway(callTokens, gatewayUrls)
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
            { environment -> newCallNow(callTokens, callUrls, environment) },
            scope,
            takeMicrophone = turns::stop,
        )
        parts = Parts(
            log = log,
            turn = turn,
            runner = turns,
            call = calls,
            systemCalls = newTelecomCalls(this, getString(R.string.app_name), CallLog { Log.i(CALL_LOG_TAG, it) }),
            callUrls = callUrls,
            gatewayUrls = gatewayUrls,
            auth = auth,
            providers = providers,
            reports = newReports(newFileReportStore(this), ReportClock { Instant.now() }),
            signInHandoff = oidc,
            scope = scope,
            ready = auth.state.map(Readiness::of)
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

    /** A call to the service at the address chosen now (settings, else local.properties). */
    private fun newCallNow(tokens: TokenSource, urls: UrlStore, environment: CallEnvironment): Call {
        val config = try {
            CallConfig.parse(urls.saved() ?: BuildConfig.CALL_URL, allowCleartext = BuildConfig.DEBUG)
        } catch (e: IllegalArgumentException) {
            Log.e(CALL_LOG_TAG, "call URL is invalid: ${e.message}")
            null
        }
        if (config == null) {
            Log.w(CALL_LOG_TAG, "call not configured: enter the address in the settings")
            return newFailedCall(EndReason.NOT_CONFIGURED)
        }
        Log.i(CALL_LOG_TAG, "call service: $config")
        val log = CallLog { Log.i(CALL_LOG_TAG, it) }
        return newCall(
            CallPorts(
                transport = newOkHttpCallTransport(config, callHttp),
                tokens = newCallTokens(tokens),
                microphone = newCallMicrophone(log),
                speaker = newCallSpeaker(),
                environment = environment,
                clock = CallClock { Instant.now() },
                log = log,
            ),
            CallSettings(version = BuildConfig.VERSION_NAME),
        )
    }

    /** The gateway at the address chosen in the settings, else the build's (local.properties). */
    private fun gateway(tokens: TokenSource, urls: UrlStore): HomeGateway {
        val client by lazy { newGatewayHttpClient() }
        return newSwitchingGateway({ urls.saved() ?: BuildConfig.GATEWAY_URL }) { newHomeGateway(it, tokens, client) }
    }
}

/** What the phone screen, the service and the car screen share. Plain holder, no rules. */
class Parts(
    val log: ObservableTurnLog,
    val turn: VoiceTurn,
    val runner: TurnRunner,
    val call: CallRunner,
    val systemCalls: SystemCalls,
    val callUrls: UrlStore,
    val gatewayUrls: UrlStore,
    val auth: SwitchableAuth,
    val providers: ProviderStore,
    val reports: Reports,
    val signInHandoff: BrowserHandoff,
    /** The application's scope, for work that must outlive a screen (sign-in). */
    val scope: CoroutineScope,
    /** Whether Ask and Call have a credential: the login. */
    val ready: StateFlow<Readiness>,
)

val Context.parts: Parts
    get() = (applicationContext as JayanticApp).parts
