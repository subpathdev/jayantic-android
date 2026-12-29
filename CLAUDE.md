# CLAUDE.md

Instructions for coding agents in **jayantic-android**: the Android and Android Auto app of the Jayantic assistant (Kotlin, Jetpack Compose).

- Layout and layering: README, **Code layout**. `voice/`, `call/`, `auth/` and `report/` are the domain and import nothing from Android or HTTP; adapters implement their ports.
- Types that carry a rule or a secret validate on creation; tokens print redacted.
- Never log what was said, a transcript, an answer or a token. Never commit `local.properties` or a key.
- What was said and answered is not stored. The one exception: an answer the user reports with **Report answer** is kept in the app's private storage on the phone, excluded from backup, until they delete it. It is not logged or sent anywhere.
- UI strings are in `values/` and `values-de/`: keep both.
- Other sessions often change the same files: rebase on `main` before a pull request.
- This repository is public: no internal hostnames, IP addresses, keys or other details of one deployment in code or docs.

## Verify before handing over

`./gradlew assembleDebug testDebugUnitTest lintDebug`. Say what was tried on a device or emulator and what was not; Keystore, microphone and car behaviour need a real device.

## Working rules

- Technical text (code, comments, commits, PRs, docs) is in English, even for a German UI.
- Work goes on a branch and lands through a pull request, never as commits straight to `main`. Don't merge without the owner's OK.
- Commits are [Conventional Commits](https://www.conventionalcommits.org/): they decide the release (`docs/releases.md`). Never tag or upload an APK by hand.
- The app signing key, the Play upload key and their passwords exist only in GitHub secrets, the owner's backup and (app signing key) Play App Signing: never in the repository, a log or a command line.
- A change that alters behaviour updates the README, `docs/` and `catalog-info.yaml` in the same pull request. Check the docs with `mkdocs build --strict` (`mkdocs-techdocs-core`, versions in the `docs` CI job).
