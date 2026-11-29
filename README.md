# jayantic-android

Android front end for [Jayantic](#about-jayantic), a self-hosted assistant. This first version is a
**front-end probe**: it checks that a voice session can be started from a button in the phone app
and from a button on the **Android Auto** screen, records 5 s from the phone or car microphone, and
reports how it went (latency, lock state, whether Android silenced the microphone).

Later versions add the voice pipeline (speech to the home server) and the **phone bridge**
(a foreground service that dials out over WireGuard and lets the server start apps such as Spotify).
Both live in this one app, so they share the WireGuard path, the device token, the foreground
service and the Android Auto entry.

## What it does today

| Start from | Microphone | Runs in |
| :--- | :--- | :--- |
| "Start voice test" in the phone app | phone (`AudioRecord`, 16 kHz mono) | foreground service of type `microphone`, keeps recording when the screen turns off |
| "Start voice test" on the Android Auto screen | car (`CarAudioRecord`, car API level 5+) | the car session |

Each result shows the outcome (`RECORDED`, `SILENCED`, `FAILED`, `BUSY`), whether the phone was
locked at the start, the time from tap to start and from start to the first samples, and the peak
and RMS level. Results are kept in memory (last 20) and logged:

```bash
adb logcat -s JayanticVoice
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

## Try it on an emulator

```bash
avdmanager create avd -n jayantic_pixel10 -d pixel_10 -k "system-images;android-37.0;google_apis_playstore;x86_64"
emulator -avd jayantic_pixel10
```

The emulator's microphone is the host's (or silence), so expect `RECORDED` with a very low level.

### Android Auto (desktop head unit)

1. On the emulator, sign in to the Play Store and update **Android Auto** (the image only ships a stub).
2. In Android Auto, tap the version number ten times to unlock developer settings, enable
   **Unknown sources**, then choose **Start head unit server** from the menu.
3. Install the head unit: `sdkmanager "extras;google;auto"`. On Debian it needs `libc++1`.
4. Forward the port and start it:

```bash
adb forward tcp:5277 tcp:5277
$ANDROID_HOME/extras/google/auto/desktop-head-unit
```

Jayantic shows up in the launcher of the head unit. Debug builds accept any car host; release
builds only accept the hosts in `app/src/main/res/values/hosts_allowlist.xml`.

## Code layout

```
app/src/main/java/de/subpath/jayantic/
  voice/     domain: session rules (VoiceProbe), results, ports (Microphone, LockState, Clock, SessionLog)
  device/    adapters: phone microphone, car microphone, keyguard lock state
  phone/     phone transport: MainActivity (Compose) and the microphone foreground service
  car/       Android Auto transport: CarAppService, session and the voice screen
  JayanticApp.kt  wires the parts once per process
app/src/test/  unit tests for the domain with a fake microphone and clock
```

The domain knows nothing about Android; adapters implement its ports, and the phone and car
transports only use the domain's interfaces.

## About Jayantic

Jayantic is a personal, self-hosted assistant: a local LLM with MCP tools (Spotify, calendar, …)
behind an OAuth-protected gateway, reached from the phone over WireGuard. This repo contains no
secrets and no server addresses.

## License

Apache 2.0, see [LICENSE](LICENSE).
