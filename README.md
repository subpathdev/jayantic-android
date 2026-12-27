# jayantic-android

Android front end for [Jayantic](#about-jayantic), a self-hosted assistant. It runs **one voice
turn**: press the button in the phone app or on the **Android Auto** screen, speak, and hear the
answer, in the car through Android Auto's audio. No tools and no conversation history yet; the
phone talks to the home services directly over HTTPS. **It works on the home Wi-Fi only** (see
[Network](#network)).

A second mode, **Call**, keeps one WebSocket open to the Jayantic call service and talks in both
directions without a button per question (see [Call mode](#call-mode)); it can also be started
from the **Android Auto** screen (see [Call in the car](#call-in-the-car)).

Later versions add tools, history, WireGuard and the **phone bridge** (a foreground service that
dials out and lets the server start apps such as Spotify). Both live in this one app, so they
share the network path, the device token, the foreground service and the Android Auto entry.

## What it does today

| Start from | Microphone | Runs in |
| :--- | :--- | :--- |
| "Ask" in the phone app | phone (`AudioRecord`, 16 kHz mono) | foreground service of type `microphone`, keeps going when the screen turns off |
| "Ask" on the Android Auto screen | car (`CarAudioRecord`, car API level 5+) | the app's turn runner (no foreground service of its own, see [Known limits](#known-limits)) |

One turn:

1. **Listen** until the user stops speaking (1.2 s of quiet after speech; gives up after 6 s
   without speech, stops after 20 s). Speech must be at least three times louder than the
   background noise the app measured in the first half second (and above a minimum level), so
   engine noise in the car doesn't keep the recording open. Meanwhile the app asks the home gateway for its model list,
   which wakes the home server if it sleeps, and has Ollama load the model.
2. **Wake**: if the server hasn't answered after 1.5 s it is asleep (it powers off after 30 min
   idle; Wake-on-LAN takes about 45 s). The screens show "waking up" and, once the user has
   stopped speaking, the phone's own voice says so. The turn waits up to 90 s.
3. **Speech-to-text**: `POST /v1/audio/transcriptions` (speaches, Whisper large-v3-turbo, `de`).
4. **Answer**: `POST /v1/chat/completions` with `gemma4:12b-it-q4_K_M`, streamed, thinking off.
5. **Text-to-speech** per sentence as it arrives: `POST /v1/audio/speech` (voice-router picks
   the German or English Piper voice), so the first sentence plays while the model still writes.
6. **Play** with `AudioTrack` as assistant speech (`USAGE_ASSISTANT`): with Android Auto it
   comes out of the car's speakers; music is ducked.

Each result shows the outcome (`ANSWERED`, `NO_SPEECH`, `SILENCED`, `MIC_FAILED`,
`BACKEND_UNAVAILABLE`, `STT_FAILED`, `LLM_FAILED`, `TTS_FAILED`, `PLAYBACK_FAILED`, `BUSY`), the
recording measurements (lock state, tap to start, first samples, length, peak and RMS level)
and the time per stage: wake (only if the server slept), speech-to-text, the model's first and
last text, text-to-speech, **first audio** (end of speaking to the answer starting; the user's
wait) and the total. Results are kept in memory (last 20) and logged without what was said:

```bash
adb logcat -s JayanticVoice
```

The phone screen also shows the transcript and the answer; the car screen and the log don't.

## Continue in Claude

Every result card with a transcript has a **Continue in Claude** button. It shares **only the
text of what you said** (no audio, not Jayantic's answer) with the official Claude app
(`ACTION_SEND`, `text/plain`, limited to `com.anthropic.claude`), where you continue the chat on
your Claude plan; no API key and no API costs. **Ask** works as before; the button is a second
step after it, so a turn still runs through the home model first.

- Outside apps can only start something new in Claude, not add to an existing chat.
- Anthropic doesn't document this share target (only "Send to widget"); it worked on a
  Pixel 7 on 2026-12-27.
- If no activity of the Claude app takes the text, a toast says the app is missing.

## Call mode

Tap **Call** next to **Ask** on the main screen, then **Start call**. A call is one WebSocket to the
call service (protocol: `docs/protocol.md` of the jayantic-call repository; JSON control
messages plus binary 16 kHz mono PCM frames). The app finds speech itself (an energy endpointer
that follows the noise floor), sends only the speech, plays the streamed answer and **lets you
interrupt it**: speech for 250 ms while the answer plays or is being prepared stops playback at
once and sends `interrupt` with the exact number of milliseconds that were played, so the service
keeps only what you heard. The call survives screen off and the app in the background (a
foreground service of type `microphone`, with a **Hang up** action in the notification).

| Topic | Behaviour |
| :--- | :--- |
| Audio | `AudioRecord` with `VOICE_COMMUNICATION`, the platform `AcousticEchoCanceler` and `NoiseSuppressor` where the device has them (`adb logcat -s JayanticCall` says whether each is on); `AudioTrack` as voice communication; audio mode `MODE_IN_COMMUNICATION`; audio focus. |
| Route | A Bluetooth headset first, then a wired or USB headset, else the loudspeaker. Plugging in or out switches while the call runs. Without a headset **and** without echo cancellation the call is half duplex (the microphone is ignored while the assistant speaks) because it would hear itself; the screen shows the route and whether echo cancellation is on. |
| Reconnect | A dropped connection is resumed with the session id: at once, then 0.5, 1, 2 and every 4 s; at once again when Android reports a new network; gives up after 60 s. An answer cut off by the drop is not replayed. An unknown session starts a new call and the screen says that the service forgot what was said. |
| Token | Asked per connection and per renewal from the `TokenSource` (the Pocket ID login, see [Login](#login-pocket-id)). On `token.expiring` the app sends a fresh `token`; a refused renewal is retried three times. |
| Phone and focus | A ringing phone or another app taking the audio for a moment **pauses** the call (playback stops, the microphone is ignored, the screen says so) and it goes on when the audio is back. A phone call that is answered, or another app taking the audio for good, **ends** the call. |
| Endings | The screen says why a call ended: hung up, 30 minutes reached, two minutes of silence, replaced by another call, refused key, service busy, connection lost for a minute, microphone or speaker failed, phone call, focus lost. |

Measurements go to `adb logcat -s JayanticCall` without what was said: time to connect and to
`ready`, last word to first audio, how long stopping playback took on a barge-in, state changes,
reconnects.

The service address comes from `jayantic.callUrl` in `local.properties` and can be changed in the
settings at the bottom of the call screen (saved on the phone; "Use default" goes back):

```properties
jayantic.callUrl=wss://mcp.subpath.de/voice/v1/call
```

Release builds only accept `wss://`. **Debug builds also accept `ws://`** (a debug-only network
security config), for a development service on the home network. The call sends the Pocket ID access token as the bearer token.
Permissions: the microphone (required), notifications, Bluetooth (to see a headset) and, on
Android 17, the local network.

### Call in the car

On the Android Auto screen the **Call** action next to **Ask** opens the call screen: the call's
state, what you said and the answer (cut to a few lines), a big **Start call** / **Hang up** action
and **Interrupt**, which stops the answer that is being spoken without a word (the service goes
back to listening, protocol section 5.1). The car screen is only a view and a remote control:

| Topic | Behaviour |
| :--- | :--- |
| Where it runs | The same call as on the phone: the app's `CallRunner`, the WebSocket transport and the microphone foreground service `CallService` (notification with **Hang up**). Leaving the car screen or going back does not end the call. |
| Microphone | The car's microphone through `CarAudioRecord` (16 kHz mono, car API level 5), not the phone's. The head unit's signal path is the echo reference, so the call reports echo cancellation as on and stays **full duplex with barge-in by voice** (checked in a car with the answer playing from the car speakers). |
| Speaker | `AudioTrack` as assistant speech (`USAGE_ASSISTANT`), which Android Auto plays through the car's speakers and ducks media for. |
| Audio mode | Untouched: no `MODE_IN_COMMUNICATION`, no communication device (they would pull the sound onto the phone's speaker or a headset). The route is `car`. |
| Half duplex | The rule is unchanged: without echo cancellation and without a headset the call ignores the microphone while the assistant speaks. In the car this applies only if the microphone stream reports no echo cancellation (`CarCallMicrophone`). |
| Focus | Audio focus as the assistant. A navigation prompt (another app taking the focus for a moment) pauses the call and it goes on afterwards; a phone call ends it. |
| Car session ends | A call started from the car hangs up when the car session ends (the phone left the car): it has no microphone or speakers any more. A call started on the phone goes on. |
| Host overlay | While the app records through `CarAudioRecord`, Android Auto shows its own voice overlay over the screen. **A touch on the screen is taken by the overlay** and makes the host stop the recording; the call then reopens the recording (logged as `the host stopped the recording, reopening`) and goes on, but the touch does not reach **Hang up** or **Interrupt**. Barge-in by voice and **Hang up** in the phone's notification work; the buttons are for when the overlay is not shown. |
| "Ask" | Disabled while a call runs: they share the microphone (see [Ask and Call side by side](#ask-and-call-side-by-side)). |
| Network | The call service address is the same as on the phone (`jayantic.callUrl` or the call settings). Over mobile data in the car the phone needs the VPN to the home network. |

If the car cannot start the foreground service (Android refuses it from the background), a toast
says to start the call on the phone.

## Ask and Call side by side

Both buttons sit next to each other on the phone and on the car screen. They share one
microphone, so only one of them records at a time:

- while a call runs, **Ask** is disabled and no voice turn starts (**Call** stays enabled to get
  back to the call);
- starting a call cancels a running voice turn and opens the microphone only after the turn let
  go of it.

They use different credentials, see [Login](#login-pocket-id) and [Development key](#development-key-not-for-release).

## Network

The gateway's hostname resolves to a **LAN address**, so the app reaches it **on the home Wi-Fi
only**. On mobile data or another network every turn ends as `BACKEND_UNAVAILABLE` with a
network error, and the car (mobile data) doesn't work until the phone can reach the gateway
from outside (WireGuard, or the Voice API from ADR-0030).

## Configuration

The home gateway's address (and, for development only, its API key) are not in the repo. Put them into `local.properties`
in the repository root (git-ignored); the build copies them into `BuildConfig`:

```properties
jayantic.gatewayUrl=https://<gateway host>/
jayantic.apiKey=<the phone's gateway API key>        # development only, see "Development key"
jayantic.devStaticKey=true                          # debug builds only: use the key while signed out
jayantic.callUrl=wss://<call service host>/voice/v1/call   # optional, for call mode
```

The URL is the gateway's OpenAI-compatible root (`/v1/...` is appended) and must be HTTPS. The
key is in `~/.config/agentgateway/jayantic-android.key`; append it without printing it:

```bash
printf 'jayantic.apiKey=%s\n' "$(cat ~/.config/agentgateway/jayantic-android.key)" >> local.properties
```

Without both values the app still builds (CI does) and every turn ends as
`BACKEND_UNAVAILABLE, error: not configured`. Never commit `local.properties` or the key. A debug
APK built this way carries the key in its `BuildConfig`; don't hand it out.

## Login (Pocket ID)

Both modes use **your own login**, not a shared key (ADR-0030). Tap **Sign in with Pocket ID** on
the main screen, confirm your passkey in the browser, and you are back in the app, which now says
"Signed in as <name>". While nobody is signed in, **Ask** and **Call** are disabled with a hint
(unless the [development key](#development-key-not-for-release) is on).

| Topic | Behaviour |
| :--- | :--- |
| Flow | OIDC authorization code with PKCE (S256) through [AppAuth](https://github.com/openid/AppAuth-Android) 0.11.1, in the system browser (Custom Tab). Discovery document `https://id.subpath.de/.well-known/openid-configuration`; public client `d5ab0049-649b-4d1c-ae52-16fd473c0ed7` (not a secret); redirect `de.subpath.jayantic:/oauth2redirect`; scopes `openid profile offline_access`; `resource=https://mcp.subpath.de/voice` on the authorization and token requests, so the access token's `aud` is the Voice API (the app checks it and refuses a token for another audience). |
| Redirect | Pocket ID accepts the redirect exactly as registered (`...:/oauth2redirect`) and answers on its normalised form `de.subpath.jayantic://oauth2redirect/`. The manifest claims the whole scheme, so both reach AppAuth. |
| Tokens | The access token lives 10 minutes, **in memory only**. It is refreshed when less than a minute is left, once for all callers at the same time (voice turn, call, renewal during a call). Refresh works with the phone locked. The refresh token (30 days) is the only long-lived secret. |
| Storage | AES-256-GCM, key in the Android Keystore (hardware-backed where available; **no** screen-lock or biometric binding, so a start from the car works after the first unlock), ciphertext in a file in private storage that is excluded from backup and device transfer. Chosen over the deprecated `androidx.security:security-crypto`. If the key or file is lost the app is simply signed out. |
| Ends | `invalid_grant` (expired, revoked, removed from the group) goes back to signed out with "Your login ended"; a network error keeps the login and tries again on the next request. **Sign out** forgets the token on the phone (it is not revoked at Pocket ID; remove the app in Pocket ID's Settings → Apps for that). |
| Logs | `adb logcat -s JayanticAuth` shows events, the access token's audience and expiry and the names of the ID token's claims, never a token. Tokens print as `...(redacted)`. |

The Keystore key itself can only be tested on a device; the encryption, the file format and the
failure cases run as unit tests with a software key.

### Development key (not for release)

**Ask needs this key today.** The gateway behind Ask (`jayantic.gatewayUrl`) only accepts API
keys and answers a Pocket ID token with HTTP 401; only the call service takes the login. Until the
gateway accepts the token on its model and speech routes, switch the key on, **only** in a debug
build, in `local.properties`:

```properties
jayantic.devStaticKey=true
```

With the switch, **Ask always uses the key**, signed in or not. **Call** uses the login, and the
key only while nobody is signed in; a failed token refresh never falls back to it. Release builds
always get an empty key and `false` from `app/build.gradle.kts`, and the code checks
`BuildConfig.DEBUG` as well, so `jayantic.apiKey` in `local.properties` cannot end up in or be
used by a release build. Without the switch, Ask sends the login token and works only once the
gateway accepts it.

Debug builds can force a token request (and so a refresh of an old token):

```bash
adb shell am broadcast -a de.subpath.jayantic.DEBUG_REFRESH
```

## Requirements

- JDK 17 or newer (built with Temurin 21)
- Android SDK with `platforms;android-37.2`, `build-tools;36.1.0` and `platform-tools`
- A phone or emulator with Android 14 (API 34) or newer

`local.properties` (not committed) or `ANDROID_HOME` points Gradle at the SDK.

## Build and test

```bash
./gradlew assembleDebug testDebugUnitTest lintDebug
```

The APK lands in `app/build/outputs/apk/debug/app-debug.apk`.

## Install

On a phone with USB debugging (or wireless debugging) enabled:

```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

The app asks for the microphone and notification permissions on the first tap.

## Try it on the Pixel 7

1. Put the URL and key into `local.properties` (see [Configuration](#configuration)), connect the
   phone to the **home Wi-Fi** and run `./gradlew assembleDebug`, then install with `adb install -r`.
2. Open **Jayantic**, tap **Ask**, allow microphone and notifications. Ask a short question
   ("Wie hoch ist die Zugspitze?"). Expect: status "Ich höre…", then transcribing, thinking,
   speaking; the answer plays and the card shows `ANSWERED` with the stage times. If the home
   server was off, the phone says it is waking up first (about 45 s).
3. Three checks that only a real phone can show:
   1. **Screen off:** tap **Ask**, switch the screen off at once, speak, wait. The foreground
      notification stays, the answer plays, the result is `ANSWERED` (see `adb logcat -s
      JayanticVoice`).
   2. **Locked phone:** tap **Ask**, lock the phone with the power button, speak. Same
      expectation; the log line says `locked`. Try a second tap on **Ask** while a turn runs
      (unlock, tap again): the turn must keep going, not stop.
   3. **Car:** with Android Auto connected (cable or wireless), open **Jayantic** on the car
      screen, tap **Ask**, speak into the car microphone. The answer should come out of the car
      speakers and music should duck. Leave the app on the car screen mid-answer and come back:
      the turn should still finish. A call or navigation prompt during the answer pauses it.
4. Away from the home Wi-Fi a turn must fail cleanly as `BACKEND_UNAVAILABLE` (network).

## Try it on an emulator

### One-time setup

The SDK tools (`emulator`, `adb`, `avdmanager`) must be on the `PATH`, e.g. via `ANDROID_HOME`:

```bash
export ANDROID_HOME="$HOME/Android/Sdk"
export PATH="$ANDROID_HOME/platform-tools:$ANDROID_HOME/emulator:$ANDROID_HOME/cmdline-tools/latest/bin:$PATH"
```

Create a Pixel 10 with the Google Play image (Play is needed for Android Auto):

```bash
sdkmanager "system-images;android-37.0;google_apis_playstore;x86_64" "emulator" "platform-tools"
avdmanager create avd -n jayantic_pixel10 -d pixel_10 -k "system-images;android-37.0;google_apis_playstore;x86_64"
```

Turn on the computer keyboard for the emulator (the default is the on-screen keyboard only),
then restart it:

```bash
sed -i 's/^hw.keyboard=no/hw.keyboard=yes/' ~/.android/avd/jayantic_pixel10.avd/config.ini
```

The clipboard is shared with the computer, so a password copied from the password manager can be
pasted into the emulator (long-press the field → Paste).

### Start, install, update

1. Start the emulator and wait until the home screen shows:

   ```bash
   emulator -avd jayantic_pixel10
   ```

2. In a second terminal, build and install the app:

   ```bash
   ./gradlew assembleDebug
   adb install -r app/build/outputs/apk/debug/app-debug.apk
   ```

3. Open **Jayantic** on the emulator and tap the microphone. The first tap asks for the
   microphone and notification permissions. A real turn needs the configuration above and an
   emulator that reaches the gateway.

After a code change, repeat step 2 and swipe the app away before opening it again. The install
goes into the emulator's user data and survives a restart, **unless** the emulator was started
with `-read-only` (that mode throws all changes away when it stops).

The emulator's microphone is the host's (or silence); with silence expect `NO_SPEECH` or `SILENCED`.

### Android Auto (desktop head unit)

The desktop head unit (DHU) is a window that plays the car screen; the emulator plays the phone.
They talk over adb port 5277.

**One-time setup**

1. Install the DHU and the library it needs (Debian):

   ```bash
   sdkmanager "extras;google;auto"
   sudo apt install libc++1
   ```

2. On the emulator, open the **Play Store**, sign in with a Google account and update
   **Android Auto** (the image only ships a stub). Open Android Auto once and accept its prompts.
3. Unlock Android Auto's developer settings: *Settings → Connected devices → Connection
   preferences → Android Auto*, scroll down and tap **Version** about ten times, confirm.
4. In Android Auto, open the **⋮** menu → **Developer settings** and turn on
   **Unknown sources** (otherwise sideloaded apps such as Jayantic don't show up in the car).

**Each time**

1. Start the emulator and install the app (see above).
2. In Android Auto, open the **⋮** menu → **Start head unit server**. A notification
   "Head unit server running" appears.
3. On the computer, forward the port and start the DHU from its folder:

   ```bash
   adb forward tcp:5277 tcp:5277
   cd "$ANDROID_HOME/extras/google/auto" && ./desktop-head-unit
   ```

4. The DHU window shows the car screen. Accept any prompts on the emulator (permissions,
   "connect to car"). Open the app launcher in the DHU and pick **Jayantic**.
5. Tap **Ask**. The first time, the microphone permission is asked on the phone
   (emulator). The DHU uses the computer's microphone as the car microphone.
6. Read the result on the car screen or with `adb logcat -s JayanticVoice`.

**Testing a call in the DHU**

1. Install a debug build whose `jayantic.callUrl` is reachable from the phone. With a phone on
   USB and a development call service on the computer, use a tunnel instead of the network:

   ```bash
   # local.properties: jayantic.callUrl=ws://127.0.0.1:18080/v1/call (debug builds accept ws://)
   adb reverse tcp:18080 tcp:18080
   # on the computer, in the jayantic-call repository (listening on loopback only):
   CALL_BACKEND_URL=https://<backend> CALL_BACKEND_KEY_FILE=<key file> CALL_DEV_KEY_FILE=<key file> \
   CALL_ADDR=127.0.0.1:18080 CALL_ADMIN_ADDR=127.0.0.1:19090 ./bin/call
   ```

2. Start the DHU as above and open **Jayantic → Call → Start call**. Allow the microphone on the
   phone if it asks. The phone's notification "Jayantic call" appears (the call runs there).
3. Speak into the computer's microphone; the DHU plays the answer through the computer's speakers.
   Speak while the answer plays to barge in, or press **Interrupt**. **Hang up** ends the call.
   Without a microphone the DHU can play a file as the car microphone: `mic play question.wav`
   (16 kHz mono WAV) on the DHU's console (its standard input).
4. `adb logcat -s JayanticCall` shows `route=CAR`, `car microphone: opened through CarAudioRecord`,
   the state changes, the time to first audio and `barge-in: playback stopped in … ms`.

The DHU's microphone and speakers are not a car: with the computer's speakers next to its
microphone you may hear echo the head unit would remove. Judge barge-in in a real car.

To stop: close the DHU window, then in Android Auto choose **⋮ → Stop head unit server**.

If the DHU exits with `Failed to read from transport - disconnect`, nothing answers on port 5277
on the phone: Android Auto is still the stub (`adb shell dumpsys package
com.google.android.projection.gearhead | grep versionName` ends in `-stub`) or the head unit
server isn't started.

If Jayantic is missing from the DHU launcher, check *Unknown sources* (step 4 of the setup) and
that the debug build is installed. Debug builds accept any car host; release builds only accept
the hosts in `app/src/main/res/values/hosts_allowlist.xml`.

## Code layout

```
app/src/main/java/de/subpath/jayantic/
  auth/      domain of the login: Auth (sign-in, sign-out, a valid access token with a one-minute
             refresh margin and single-flight refresh), SessionState, typed values (Issuer, ClientId,
             Resource, RedirectUri, Scopes, tokens that print redacted) and the ports (OidcClient,
             LoginStore, AuthClock, AuthLog)
  call/      domain of the call mode: CallMachine (the rules: states, barge-in, reconnect with
             backoff, token renewal, endings, pause on phone or focus loss; no I/O), SpeechDetector
             (energy endpointer with debounce), CallSession (executes the machine's effects against
             the ports), CallRunner (one call at a time on the app scope), values (SessionId,
             TurnId, CallToken, CallState, EndReason, Route), the messages and the ports
             (CallTransport, CallTokens, CallMicrophone, CallSpeaker, CallEnvironment, CallClock, CallLog)
  voice/     domain: the VoiceTurn use case, its rules (Endpointer, SentenceSplitter), values
             (Transcript, Sentence, AudioClip, SampleRate, Language), results and the ports
             (Microphone, Backend, SpeechToText, ChatModel, TextToSpeech, AudioPlayer,
             Announcer, LockState, Clock, TurnLog), TurnRunner (turns on an app-wide scope)
  remote/    adapters for the home gateway over HTTPS (OkHttp): backend wake check, speech-to-text,
             streamed chat, text-to-speech, the WAV format, the gateway config (typed model,
             voice and reasoning effort) and the TokenSources (the login's token, the development key); the AppAuth client for Pocket
             ID; for calls the
             WebSocket transport, its wire types (the only place that knows the JSON and the
             binary frame layout) and the call config
  handoff/   domain: hands a transcript to a chat in another app (ChatHandoff; the Claude app
             through the ShareStarter port)
  device/    adapters on the phone: phone and car microphone, AudioTrack playback with focus
             handling, the phone's own text-to-speech for notices, keyguard lock state; for calls
             the echo-cancelled microphone, the speaker with played-time ledger, the audio
             environment (mode, focus, route, phone calls, network) and the saved call address;
             for the car the call microphone (CarAudioRecord) and the car routing; the
             Keystore-sealed login store; the share intent of the handoff
  phone/     phone transport: MainActivity (Compose), the microphone foreground service of a
             voice turn, SignInActivity (runs the browser login), and for calls the call screen and
             the call foreground service
  car/       Android Auto transport: CarAppService, session, the voice screen and the call
             screen; CarCall starts and ends calls from the car (permissions, the car's audio, the
             phone's foreground service), CarCallView is the plain data the call screen shows
  JayanticApp.kt  wires the parts once per process (gateway config from BuildConfig)
app/src/test/
  voice/     the use case and the runner against fakes in virtual time; table tests for the rules
  remote/    the gateway adapters against a local HTTPS MockWebServer; WAV and config tests; the call
             transport against a MockWebServer WebSocket, the wire format and the call config
  device/    the plain rules behind playback focus, stall detection and notice language; the
             playback ledger and the route policy of calls; the sealed login file with a software key
  auth/      the login against fakes (expiry margin, single flight, invalid_grant, sign-out) and values
  call/      the machine (table tests: barge-in, reconnect, renewal, endings), the detector and the
             session against fakes in virtual time, the runner's choice of audio, the interrupt button
  car/       what the call screen shows (CarCallView)
```

The domain knows nothing about Android or HTTP; adapters implement its ports, and the phone and
car transports only use the domain's interfaces.

## Known limits

- **Home Wi-Fi only**, see [Network](#network).
- **Static API key** in `BuildConfig` until the ADR-0030 login is built.
- **Car turns have no foreground service** of their own. They run on the app's scope while
  Android Auto keeps the car-app service bound; if Android kills a turn in the car, the fix is
  to start the microphone service from the phone app while it is visible.
- Speech spoken in the first half second after the tap is taken for background noise by the
  endpointer, so don't talk before the status says "Ich höre…".
- One turn, no history, no tools. Calls keep a short history on the service but have no tools.
- **Calls:** the phone's echo cancellation is device dependent (the screen shows whether it is
  on); with the phone's loudspeaker a headset is more reliable. A call needs the call service
  reachable (home Wi-Fi until it has a public address, or the VPN in the car). In the car the call
  trusts the head unit's echo cancellation (checked in one car); another head unit may echo, and
  then barge-in by voice misfires until `CarCallMicrophone` reports no echo cancellation. The car
  screen shows only the last words, cut to a few lines; the call itself needs no screen.

## About Jayantic

Jayantic is a personal, self-hosted assistant: a local LLM with MCP tools (Spotify, calendar, …)
behind an authenticated gateway (a static API key for now, a Pocket ID login per ADR-0030),
reached from the phone over the home network (later WireGuard). This repo contains no secrets and no server addresses.

## License

Apache 2.0, see [LICENSE](LICENSE).
