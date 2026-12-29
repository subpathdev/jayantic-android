# Build and run

## Requirements

JDK 17 or newer, the Android SDK, and a phone or emulator with Android 14 or newer.

## Configuration

Server addresses are not in the repository. Enter them in the app under **Settings**; `local.properties` (git-ignored) can set defaults for your own builds, see **Configuration** in the [README](https://github.com/subpathdev/jayantic-android/blob/main/README.md). Without an address every turn ends as not configured.

## Login

Sign in with the identity provider under **Settings**. The access token is kept in memory only; the refresh token is sealed with an Android Keystore key.

## Reported answers

**Report answer** under an answer on the phone saves the time, the reason and the answer's text in the app's private storage, excluded from backup and device transfer. **Settings** lists the reports and deletes them. Nothing is sent or logged. It is the only case in which the app keeps the text of an answer.

## Build, test, install

```bash
./gradlew assembleDebug testDebugUnitTest lintDebug
```

```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Signed releases, installing and updating on a phone: [Releases and install](releases.md).

## Logs and measurements

The app has no metrics endpoint. Stage timings and state changes go to logcat, never what was said:

```bash
adb logcat -s JayanticVoice JayanticCall JayanticAuth
```
