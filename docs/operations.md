# Build and run

## Requirements

JDK 17 or newer, the Android SDK, and a phone or emulator with Android 14 or newer.

## Configuration

Server addresses are not in the repository. Set them in `local.properties` (git-ignored), see **Configuration** in the [README](https://github.com/subpathdev/jayantic-android/blob/main/README.md). Without them the app builds, and every turn ends as not configured.

## Login

Sign in with the identity provider from the main screen. The access token is kept in memory only; the refresh token is sealed with an Android Keystore key.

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
