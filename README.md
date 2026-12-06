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
   microphone and notification permissions.

After a code change, repeat step 2 and swipe the app away before opening it again. The install
goes into the emulator's user data and survives a restart, **unless** the emulator was started
with `-read-only` (that mode throws all changes away when it stops).

The emulator's microphone is the host's (or silence), so expect `RECORDED` with a very low level.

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
5. Tap **Start voice test**. The first time, the microphone permission is asked on the phone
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
