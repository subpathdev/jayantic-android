# Releases and installing on a phone

## How a release happens

Commits are [Conventional Commits](https://www.conventionalcommits.org/). Every push to `main` works
out the next version with [svu](https://github.com/caarlos0/svu) from the commits since the last tag:
`feat:` raises the minor version, `fix:` the patch version, and `docs:`, `ci:`, `chore:` and the like
don't release. While the version is 0.x a breaking change raises the minor version too. If there is a
new version, the `release` job builds a signed APK and creates the tag, the GitHub release and the
asset `jayantic-<version>.apk` in one step.

| Value in the APK | From |
| :--- | :--- |
| `versionName` | the release version, for example `0.2.1` |
| `versionCode` | major × 1 000 000 + minor × 1 000 + patch, for example `2001`. Minor and patch stay below 1000. |

Local builds are `0.0.0-dev` with `versionCode` 1. The release build doesn't use R8 (no shrinking).

## Set up the signing key (once)

Android only installs an update that is signed with the same key as the installed app. **If the key
or its password is lost, no update can be installed any more:** the app has to be uninstalled and
installed again, and a Play listing that uses the key can't be served from GitHub any more.

Create the keystore outside the repository. `keytool` asks for the password; use a long random one
from the password manager.

```bash
mkdir -p ~/jayantic-signing && chmod 700 ~/jayantic-signing && cd ~/jayantic-signing
```

```bash
keytool -genkeypair -keystore jayantic-release.p12 -storetype PKCS12 -alias jayantic -keyalg RSA -keysize 4096 -validity 10000 -dname "CN=Jayantic"
```

Back it up before anything else: attach `jayantic-release.p12` to a password manager entry that also
holds the password and the alias `jayantic`, and keep that database backed up. Check the backup by
saving the attachment to another place and running `keytool -list -v -keystore <that file>`: the
`SHA256` fingerprint must match the original's.

Give the key to GitHub Actions. The first command sends the file, the second asks for the password,
so neither lands in the shell history:

```bash
base64 -w0 jayantic-release.p12 | gh secret set JAYANTIC_KEYSTORE_BASE64 -R subpathdev/jayantic-android
```

```bash
gh secret set JAYANTIC_KEYSTORE_PASSWORD -R subpathdev/jayantic-android
```

Once the backup is checked, delete the working copy (`rm -r ~/jayantic-signing`).

## Server addresses in releases

A release is built without `local.properties`. The addresses come from two optional secrets:

```bash
gh secret set JAYANTIC_GATEWAY_URL -R subpathdev/jayantic-android
```

```bash
gh secret set JAYANTIC_CALL_URL -R subpathdev/jayantic-android
```

**The APK is a public download, so anyone can read the addresses in it.** A secret only keeps them
out of the repository and the build log. Without `JAYANTIC_GATEWAY_URL` a released app can't run
**Ask** (`not configured`). Without `JAYANTIC_CALL_URL` the call address can still be entered on the
call screen.

## Build a signed APK locally

```bash
read -rs JAYANTIC_KEYSTORE_PASSWORD && export JAYANTIC_KEYSTORE_PASSWORD
```

```bash
JAYANTIC_VERSION=0.1.0 JAYANTIC_KEYSTORE_FILE="$HOME/jayantic-signing/jayantic-release.p12" ./gradlew assembleRelease
```

The keystore path must be absolute. Without `JAYANTIC_KEYSTORE_FILE` the result is
`app-release-unsigned.apk`, which can't be installed.

## Install and update with Obtainium

[Obtainium](https://github.com/ImranR98/Obtainium) installs apps straight from GitHub releases and
reports new ones.

1. A debug build from a computer is signed with another key. **Uninstall it first**; the app's
   settings and login go with it, so sign in again afterwards.
2. Install Obtainium from its GitHub releases page and allow it to install apps.
3. In Obtainium choose **Add App**, enter `https://github.com/subpathdev/jayantic-android` and add it.
4. Tap **Install**, then open Jayantic and tap **Sign in with Pocket ID**.

Updates: Obtainium checks in the background and offers the new version; settings and login stay.
A debug build can't be installed over a release (uninstall first, as above).

To check where an APK comes from, compare its certificate with your key's `SHA256` fingerprint:

```bash
apksigner verify --print-certs jayantic-<version>.apk
```

**The app is on the car screen of a real car only when it was installed by Google Play.** A release
from GitHub works on the phone, and on the car screen only in the desktop head unit with *Unknown
sources* (see the README).

Google is introducing
[developer verification](https://developer.android.com/developer-verification) for apps installed
outside Play on certified devices, with a global rollout announced for 2027. Before it reaches your
country, either register the package and key there or expect the extra steps of installing an
unregistered app.

## Later: Play internal testing (car screen in a real car)

Not set up. What it takes:

1. A Play Console developer account (one-time fee, identity check) and a new app with the package
   name `de.subpath.jayantic`.
2. **Before the first rollout, change the app signing key to your own.** By default Google generates
   the keys, and then the Play build and the GitHub APK have different signatures, so switching means
   uninstalling. In **Play app signing → Change key**, choose to provide a copy of your own key and
   follow the PEPK tool instructions with `jayantic-release.p12`, alias `jayantic`
   ([Play App Signing](https://support.google.com/googleplay/android-developer/answer/9842756)).
   Google then holds a copy of the private key.
3. Create a separate **upload key** and register its certificate. Play takes an app bundle (`.aab`)
   signed with it, so the pipeline needs a `bundleRelease` step with its own secrets.
4. Upload to the **internal testing** track, add your Google account as a tester, open the opt-in
   link and install from Play. Internal testing has no car form factor review
   ([distribute to cars](https://developer.android.com/training/cars/distribute)); closed, open and
   production tracks do, and the app's car category has to fit its policy.
5. Play needs a `versionCode` higher than the last upload, which the release version already gives.

Once the phone has the Play build, update it through Play and turn updates off in Obtainium: an
update installed by another store makes it the installer, and the car screen may then drop the app
(not tried).
