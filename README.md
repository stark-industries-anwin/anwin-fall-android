<h1 align="center">Anwin Fall for Android</h1>

<p align="center">
  <a href="https://github.com/stark-industries-anwin/anwin-fall-android/actions/workflows/build-android.yml"><img src="https://github.com/stark-industries-anwin/anwin-fall-android/actions/workflows/build-android.yml/badge.svg" alt="Build Android APK"></a>
  <a href="LICENSE"><img src="https://img.shields.io/badge/license-MIT-blue" alt="License: MIT"></a>
  <img src="https://img.shields.io/badge/Android-8.0%2B-3DDC84" alt="Android 8.0+">
</p>

<p align="center"><b>Android companion to <a href="https://github.com/stark-industries-anwin/anwin-fall">Anwin Fall for Windows 11</a> — voice &amp; screen assistant powered by Google Gemini.</b></p>

<p align="center">
  <img src="assets/anwin-fall-banner.jpg" alt="Anwin Fall" width="760">
</p>

---

## Download & Install (Easy One-Tap APK)

1. On your Android phone, download **[`AnwinFall-Android.apk`](https://github.com/stark-industries-anwin/anwin-fall-android/releases/download/android-latest/AnwinFall-Android.apk)** *(SHA-256 checksum on the [Releases page](https://github.com/stark-industries-anwin/anwin-fall-android/releases/tag/android-latest))*.
2. Tap the downloaded APK and allow **Install unknown apps** if Android asks.
3. Open **Anwin Fall**, go to **Voice & AI**, paste your **Google AI Studio (Gemini) API Key** once (encrypted with **Android Keystore AES-256**), and tap **Save Key**.
4. Go to **Safety**, enable **Accessibility Service** (and optionally **Floating HUD Overlay** and **Microphone**).
5. Return to **Dashboard**, pick your mode (**Plan** / **Guide** / **Control**), and tap **Talk** or type a command!

> **Automatic Updates:** Anwin Fall checks this repository automatically for new verified APK builds, checks the SHA-256 digest, and shows an **Update ready — Install** banner at the top of the app.

---

## Key Features

- **Hands-Free Toggle Voice Control:** Tap **Talk** once to wake the microphone and keep listening continuously; tap again (or say `"stop"`) to turn it off. Optional spoken replies via Android Text-to-Speech.
- **No-Root Phone Control (`AccessibilityService`):** Reads visible UI elements (never password values), captures guarded screenshots on Android 11+ (`API 30+`), taps, swipes, scrolls, enters text, presses Back/Home/Recents, and opens apps by name.
- **Floating HUD Overlay & Emergency Stop:** Draggable midnight-navy pill with status dot, quick Mic toggle, and instant **Stop** button — plus a persistent notification Stop button.
- **3 Safe Modes:**
  - **Plan (Dry-run):** Explains what it would do without touching the screen.
  - **Guide:** Tells you the next step without acting.
  - **Control:** Performs real taps, swipes, typing, and app launches with safety confirmations.
- **Persistent Memory:** Remembers your preferences across restarts (refuses saving API keys or secrets).
- **Same Midnight-Navy Studio UI:** Cohesive dark theme with `#0A0E17` canvas, `#111827` cards, and `#38BDF8` electric-cyan accents matching Anwin Fall for Windows 11.

---

## Security & Privacy

- **Android Keystore Encryption:** API keys are stored in `EncryptedSharedPreferences` (`AES256_GCM` / `AES256_SIV`) — excluded from cloud backups (`allowBackup="false"`).
- **Header-Only API Key:** Sent in `x-goog-api-key` HTTP header (never in URLs) and redacted from all logs.
- **Password & Banking Guard:** Password text (`isPassword`) is never read or typed into; password managers and common UPI/banking apps are automatically hidden from screenshots and blocked from auto-control.
- **Forced Confirmations:** Payments, UPI, calls, SMS, uninstalls, and security actions always prompt with a **Cancel / Allow** dialog.
- **HTTPS-Only Updates:** Strictly verifies GitHub host allowlist and SHA-256 before launching Android's package installer.

> **Tip for In-Place Release Upgrades:** To ensure future CI APK updates share a permanent signing key across upgrades, add `ANDROID_KEYSTORE_BASE64`, `ANDROID_KEYSTORE_PASSWORD`, `ANDROID_KEY_ALIAS`, and `ANDROID_KEY_PASSWORD` in your GitHub repository **Settings → Secrets → Actions**. Without them, CI signs with the runner's debug key.

---

## Build Locally

Open this folder in **Android Studio** (JDK 17, Android SDK 35) and press **Run**, or from terminal:

```bash
gradle testDebugUnitTest assembleRelease
```

---

## License

MIT License. See [LICENSE](LICENSE).
