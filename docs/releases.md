# Releases and installing on a phone

## How a release happens

Commits are [Conventional Commits](https://www.conventionalcommits.org/). Every push to `main` works
out the next version with [svu](https://github.com/caarlos0/svu) from the commits since the last tag:
`feat:` raises the minor version, `fix:` the patch version, and `docs:`, `ci:`, `chore:` and the like
don't release. While the version is 0.x a breaking change raises the minor version too. If there is a
new version, the `release` job builds a signed APK and creates the tag, the GitHub release and the
asset `jayantic-<version>.apk` in one step, plus the app bundle for
[Play](#play-internal-testing-car-screen-in-a-real-car) if its upload key is set.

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

## Server addresses

A release contains no server addresses: the APK is a public download, and CI builds it without
`local.properties`. Addresses are entered in the app.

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
4. Tap **Install**, then open Jayantic, tap **Settings**, enter the gateway and call service
   addresses and tap **Sign in**.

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

## Play internal testing (car screen in a real car)

A car shows the app only when Google Play installed it. The internal testing track is enough: it
has no car form factor review ([distribute to cars](https://developer.android.com/training/cars/distribute)),
takes up to 100 testers and can start before the app's store setup is complete
([internal test](https://support.google.com/googleplay/android-developer/answer/9845334)). Closed,
open and production tracks are reviewed, and the car category has to fit its policy.

Each release also carries `jayantic-<version>.aab`, the app bundle for Play, if the upload key's
secrets are set. The pipeline does **not** upload it: that is done by hand in the Play Console.

Two keys are involved:

| Key | Signs | Where it lives |
| :--- | :--- | :--- |
| App signing key (`jayantic`) | the GitHub APK, and what Play installs on phones | backup, GitHub secrets, and a copy at Google |
| Upload key (`upload`) | the bundle handed to Play | backup, GitHub secrets |

### 1. Upload key (once)

Use a new password of letters and digits only (`keytool` rejects other characters).

```bash
mkdir -p ~/jayantic-signing && chmod 700 ~/jayantic-signing && cd ~/jayantic-signing
```

```bash
keytool -genkeypair -keystore jayantic-upload.p12 -storetype PKCS12 -alias upload -keyalg RSA -keysize 4096 -validity 10000 -dname "CN=Jayantic Upload"
```

```bash
keytool -export -rfc -keystore jayantic-upload.p12 -alias upload -file upload_certificate.pem
```

Attach `jayantic-upload.p12` to a password manager entry with its password and the alias, and save.
Then give it to GitHub Actions:

```bash
base64 -w0 jayantic-upload.p12 | gh secret set JAYANTIC_UPLOAD_KEYSTORE_BASE64 -R subpathdev/jayantic-android
```

```bash
gh secret set JAYANTIC_UPLOAD_KEYSTORE_PASSWORD -R subpathdev/jayantic-android
```

The next release carries the bundle. A release made before the secrets were set has the APK only
and is not rebuilt (v0.3.0 is one): merge a `fix:` or `feat:` change to get a release with the
bundle. A lost upload key can be reset in the Play Console.

### 2. App in the Play Console

The developer account must be verified (identity, then contact phone number, plus the Android
device check) before anything can be made available on Play. Then **Create app**: name Jayantic,
*App*, *Free*. The package name is `de.subpath.jayantic`.

### 3. Your own app signing key, before the first release

New apps are enrolled with keys that Google generates. Then the Play build and the GitHub APK have
different signatures, and switching between them means uninstalling. **Change the key before you
roll out anything**, internal testing included
([Play App Signing](https://support.google.com/googleplay/android-developer/answer/9842756)):

1. In the app: **Protected with Play → Play Store protection → Manage Play app signing → Change key**.
2. Choose **Provide a copy of your app signing key**.
3. Restore `jayantic-release.p12` from the backup into `~/jayantic-signing`. Download the PEPK tool
   and the encryption key the page offers, and run the command the page shows, with
   `--keystore=jayantic-release.p12 --alias=jayantic`. Upload the resulting zip. If the page asks
   for the upload key certificate, give it `upload_certificate.pem`.
4. Check on the same page: the **app signing key certificate** `SHA-256` must equal the GitHub
   APK's (`apksigner verify --print-certs jayantic-<version>.apk`). Once the first bundle is
   uploaded, the **upload key certificate** must equal the upload key's
   (`keytool -list -v -keystore jayantic-upload.p12`).

Google then holds a copy of the app signing key. When everything is checked, delete the working
copies (`rm -r ~/jayantic-signing`).

### 4. Release to yourself

1. **Test and release → Testing → Internal testing → Testers**: create an email list with your
   Google account, select it, add a feedback address and save.
2. **Create new release**, upload `jayantic-<version>.aab` from the GitHub release, and roll it out.
3. Open the tester link (**Testers** tab, copy link) on the phone, accept, and install from Play. If
   the GitHub APK is installed, uninstall it first, so that Play is the installer.

Play may ask for a **foreground service declaration** (Monitor and improve → App content), because
the app uses the `phoneCall` and `microphone` types
([requirements](https://support.google.com/googleplay/android-developer/answer/13392821)). Each
type needs a description, what the user loses if it is interrupted, and a link to a video:

| Type | Use case to choose | Video shows |
| :--- | :--- | :--- |
| `phoneCall` | Calling: Cellular/VoIP/Telecom APIs | starting a call in the app |
| `microphone` | Background audio access | starting a recording or a voice command |

Later releases: upload the new bundle to the same track. Play needs a higher `versionCode` than the
last upload, which the release version gives. Once Play installed the app, update it through Play
and turn updates off in Obtainium: an update from another store makes that the installer, and the
car screen may then drop the app (not tried).
