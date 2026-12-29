# jayantic-android

The Android app of Jayantic, a self-hosted assistant, for the phone and Android Auto. It has two modes:

- **Ask:** one voice turn per button press, on the phone only.
- **Call:** one open connection that talks in both directions and can be interrupted. It is a real Android call, so Android Auto shows its in-call view.

Both use the home services directly over HTTPS; the person signs in with OpenID Connect.

An answer can be flagged with **Report answer** on the phone; the report stays on the phone and can be deleted under **Settings**.

The phone screens follow the system's light or dark theme; the car screens are drawn by Android Auto.

| Page | What it answers |
| :--- | :--- |
| [Architecture](architecture.md) | Layers and the two modes |
| [Build and run](operations.md) | Configuration, login, build, test, logs |
| [Releases and install](releases.md) | Versions, signing key, Obtainium, Play testing |

Behaviour in detail, emulator and Android Auto setup and known limits are in the [README](https://github.com/subpathdev/jayantic-android/blob/main/README.md).
