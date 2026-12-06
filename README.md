# MAX (Android Voice Assistant)

MAX is a bilingual (Hindi, Hinglish, and English) Android voice assistant built with Kotlin, Jetpack Compose, Material Design 3, Google Gemini via Firebase AI Logic, and the Live2D Cubism SDK (Haru avatar).

## Features
- **Live2D Haru Avatar & State Machine**: Uses the full `app/src/main/assets/Haru/` character assets (`Haru.model3.json`, `Haru.moc3`, physics, pose, expressions `F01..F08`, and `Idle` / `TapBody` motions) synchronized with `HaruState` (`IDLE`, `LISTENING`, `THINKING`, `SPEAKING`, `HAPPY`, `SAD`, `GREETING`, `ERROR`).
- **Voice-Synchronized Lip-Sync**: Real-time TTS `UtteranceProgressListener.onRangeStart` drives `MaxAvatarBridge` mouth openness and smoothly closes Haru's mouth when speech ends.
- **Google Gemini AI (`GeminiBrain`)**: Powered by Firebase AI Logic (`gemini-3.8-flash`) with Firebase App Check, streaming replies, multi-turn conversational history, and structured error/timeout handling.
- **Female Hindi + English Voice (`MaxVoice`)**: Automatic language selection, customizable speech rate/pitch, honest device female voice detection, and Voice Settings sheet.
- **Voice Recognition & Phone Control**: Hindi/English/Hinglish recognition (`SpeechListener`), wake-word mode (`ListenService`), app launching, camera/settings/contacts/alarm intents, media controls, confirmation-gated phone calls, accessibility actions (`MaxAccessibilityService`), and explicit user-permitted notification reading (`MaxNotificationListenerService`).

## Configuration & Permissions
- Gemini runs through Firebase AI Logic (`app/google-services.json` + Firebase App Check)—no client-side API key is stored in the repository or APK.
- Grant Microphone, Contacts, and Phone permissions in the app when prompted.
- Enable **MAX** in Android **Accessibility Settings** for screen gestures and background app launching.
- Optionally enable **MAX Notification Reader** in Android **Notification Access Settings** to ask MAX to read notifications.

## GitHub Actions APK / Signed AAB Build & Play Distribution
- The primary workflow at `.github/workflows/build-apk.yml` (also manually callable via `.github/workflows/build.yml`) runs two jobs: `build` (`:app:testDebugUnitTest` + `:app:assembleDebug` -> `MAX-debug-apk`) and `release` (`:app:assembleRelease` + `:app:bundleRelease` with Play Integrity DEX verification and strict `apksigner`/`jarsigner` verification -> separate `MAX-release-apk-signed` and `MAX-release-aab-signed` artifacts).
- All four **Repository secrets** (**`RELEASE_KEYSTORE_BASE64`**, **`RELEASE_STORE_PASSWORD`**, **`RELEASE_KEY_ALIAS`** e.g. `max-release`, **`RELEASE_KEY_PASSWORD`**) are required for the `release` job (under **Settings → Secrets and variables → Actions → Repository secrets**); if any secret is missing, CI fails explicitly naming only the missing secret key(s).
- Follow [`docs/PLAY_INTERNAL_TESTING.md`](docs/PLAY_INTERNAL_TESTING.md) for Google Play Console Internal Testing rollout, Play App Signing SHA-256 linkage in Firebase project `max-ai-ff190`, and Play Integrity App Check verification.