# jayantic-android

Android front end for [Jayantic](#about-jayantic), a self-hosted assistant. It runs **one voice
turn**: press the button in the phone app or on the **Android Auto** screen, speak, and hear the
answer, in the car through Android Auto's audio. No tools and no conversation history yet; the
phone talks to the home services directly over HTTPS. **It works on the home Wi-Fi only** (see
[Network](#network)).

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

## Network

The gateway's hostname resolves to a **LAN address**, so the app reaches it **on the home Wi-Fi
only**. On mobile data or another network every turn ends as `BACKEND_UNAVAILABLE` with a
network error, and the car (mobile data) doesn't work until the phone can reach the gateway
from outside (WireGuard, or the Voice API from ADR-0030).

## Configuration

The home gateway's address and API key are not in the repo. Put them into `local.properties`
in the repository root (git-ignored); the build copies them into `BuildConfig`:

```properties
jayantic.gatewayUrl=https://<gateway host>/
jayantic.apiKey=<the phone's gateway API key>
```

The URL is the gateway's OpenAI-compatible root (`/v1/...` is appended) and must be HTTPS. The
key is in `~/.config/agentgateway/jayantic-android.key`; append it without printing it:

```bash
printf 'jayantic.apiKey=%s\n' "$(cat ~/.config/agentgateway/jayantic-android.key)" >> local.properties
```

Without both values the app still builds (CI does) and every turn ends as
`BACKEND_UNAVAILABLE, error: not configured`. Never commit `local.properties` or the key. A debug
APK built this way carries the key in its `BuildConfig`; don't hand it out.

**The static key is a bootstrap.** Every request takes its `Authorization` header from a
`TokenSource` (`remote/`); the only implementation reads the key above. ADR-0030 replaces it
with a Pocket ID login (PKCE through AppAuth, refresh token in the Keystore, 10-minute access
token) against the Voice API at `https://mcp.subpath.de/voice`. That login will be another
`TokenSource`; the rest of the app doesn't change.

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
  voice/     domain: the VoiceTurn use case, its rules (Endpointer, SentenceSplitter), values
             (Transcript, Sentence, AudioClip, SampleRate, Language), results and the ports
             (Microphone, Backend, SpeechToText, ChatModel, TextToSpeech, AudioPlayer,
             Announcer, LockState, Clock, TurnLog), TurnRunner (turns on an app-wide scope)
  remote/    adapters for the home gateway over HTTPS (OkHttp): backend wake check, speech-to-text,
             streamed chat, text-to-speech, the WAV format, the gateway config (typed model,
             voice and reasoning effort) and the TokenSource (static key for now)
  device/    adapters on the phone: phone and car microphone, AudioTrack playback with focus
             handling, the phone's own text-to-speech for notices, keyguard lock state
  phone/     phone transport: MainActivity (Compose) and the microphone foreground service
  car/       Android Auto transport: CarAppService, session and the voice screen
  JayanticApp.kt  wires the parts once per process (gateway config from BuildConfig)
app/src/test/
  voice/     the use case and the runner against fakes in virtual time; table tests for the rules
  remote/    the gateway adapters against a local HTTPS MockWebServer; WAV and config tests
  device/    the plain rules behind playback focus, stall detection and notice language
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
- One turn, no history, no tools.

## About Jayantic

Jayantic is a personal, self-hosted assistant: a local LLM with MCP tools (Spotify, calendar, …)
behind an authenticated gateway (a static API key for now, a Pocket ID login per ADR-0030),
reached from the phone over the home network (later WireGuard). This repo contains no secrets and no server addresses.

## License

Apache 2.0, see [LICENSE](LICENSE).
