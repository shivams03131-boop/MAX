# MAX AI – Production Release & Play Console Internal Testing Guide

This guide documents how to sign, verify, distribute, and validate **MAX AI** (`com.aistudio.maxassistant.kxmpzq`) through **Google Play Console Internal Testing** using **Firebase project `max-ai-ff190`** and **Firebase App Check (Play Integrity)**.

---

## 1. Verified App & Security Architecture

- **Application ID**: `com.aistudio.maxassistant.kxmpzq` (`versionCode = 1`, `versionName = "1.0"`)
- **Firebase Project**: `max-ai-ff190` (Project Number `828011938720`, App ID `1:828011938720:android:bc5970f0d7de67b0a79ac5` in `app/google-services.json`)
- **App Check Variant Isolation**:
  - **Debug (`app/src/debug/...`)**: Uses `firebase-appcheck-debug` (`DebugAppCheckProviderFactory`) for developer/CI testing only.
  - **Release (`app/src/release/...`)**: Uses `firebase-appcheck-playintegrity` (`PlayIntegrityAppCheckProviderFactory`) exclusively. `firebase-appcheck-debug` and `FIREBASE_APPCHECK_DEBUG_TOKEN` are **excluded** from Release compilation and Release `.dex` bytecode.
  - **Initialization Order**: `MaxApp.onCreate()` calls `ensureAppCheckConfigured(this)` before Compose UI, `MaxController`, `GeminiBrain`, or `ImageGenManager`.
  - **Zero Debug Token Exposure**: Production UI and error messages never display or request Debug Tokens from users.

---

## 2. Existing / Upload Keystore (Once, Outside Git)

> **Important:** Never commit `.jks`, `.keystore`, `.p12`, passwords, or private keys to Git. Store your keystore and passwords in an encrypted password manager / vault. `.gitignore` already excludes `*.jks`, `*.p12`, `*release*.keystore`, and `upload-keystore*`.

Use your existing PKCS12 keystore (for example `max-release.p12` with alias `max-release`). If you do not yet have one on your local machine, generate a PKCS12 keystore outside the repo:

```bash
keytool -genkeypair -v \
  -keystore max-release.p12 \
  -storetype PKCS12 \
  -alias max-release \
  -keyalg RSA \
  -keysize 2048 \
  -validity 10000
```

Inspect and copy the **public** SHA-1 and SHA-256 fingerprints for reference:

```bash
keytool -list -v -keystore max-release.p12 -storetype PKCS12 -alias max-release | grep -E "SHA1:|SHA256:"
```

Encode the keystore as single-line Base64 (for GitHub Actions):

- **Linux / macOS**:
  ```bash
  base64 -w 0 max-release.p12
  # or on macOS:
  base64 -i max-release.p12 | tr -d '\n'
  ```
- **PowerShell (Windows)**:
  ```powershell
  [Convert]::ToBase64String([IO.File]::ReadAllBytes("max-release.p12"))
  ```

---

## 3. Configure GitHub Actions Secrets & Build Signed Release AAB

In your GitHub repository go to **Settings → Secrets and variables → Actions → Repository secrets** (do **not** place them under **Environment secrets** or the **Variables** tab) and add:

| Secret Name | Value |
| --- | --- |
| `RELEASE_KEYSTORE_BASE64` | Single-line Base64 string of your PKCS12/JKS keystore (`max-release.p12`) |
| `RELEASE_STORE_PASSWORD` | Keystore password |
| `RELEASE_KEY_ALIAS` | Key alias (e.g., `max-release`) |
| `RELEASE_KEY_PASSWORD` | Key password |

Then push to `main`/`master` or run **Actions → MAX Android Build & Release → Run workflow** (`.github/workflows/build-apk.yml`).

What the two-job workflow enforces automatically:
1. **`build` job**: Verifies `app/google-services.json` (`max-ai-ff190`, `com.aistudio.maxassistant.kxmpzq`), runs `:app:testDebugUnitTest`, builds `:app:assembleDebug`, and uploads **`MAX-debug-apk`**.
2. **`release` job (`needs: build`)**:
   - Explicitly checks all four secrets (`RELEASE_KEYSTORE_BASE64`, `RELEASE_STORE_PASSWORD`, `RELEASE_KEY_ALIAS`, `RELEASE_KEY_PASSWORD`) and **fails naming only any missing secret key(s)** rather than silently producing unsigned release builds or exposing secret values.
   - Decodes the PKCS12/JKS keystore into `$RUNNER_TEMP/max-release.p12`, verifies file existence and readability, and validates the configured alias (`max-release`) via `keytool -storepass:env` without printing credentials in logs.
   - Builds `:app:assembleRelease` and `:app:bundleRelease`.
   - Scans every `.dex` file inside both `app-release.apk` and `app-release.aab` to confirm `PlayIntegrityAppCheckProviderFactory` is present and no debug App Check symbols exist.
   - Verifies `app-release.aab` with `jarsigner -verify` (explicitly rejecting unsigned bundles) + `keytool -printcert -jarfile`, and `app-release.apk` with `apksigner verify --print-certs`.
   - Deletes the temporary keystore (`if: always()`) and uploads **`MAX-release-apk-signed`** (`app-release.apk`) and **`MAX-release-aab-signed`** (`app-release.aab`) as separate artifacts.

*(To build and sign locally instead of CI, export `RELEASE_KEYSTORE_PATH`, `RELEASE_STORE_PASSWORD`, `RELEASE_KEY_ALIAS`, and `RELEASE_KEY_PASSWORD` and run `./gradlew :app:bundleRelease` — Gradle auto-detects PKCS12/JKS and outputs the signed AAB at `app/build/outputs/bundle/release/app-release.aab`.)*

---

## 4. Google Play Console Internal Testing Setup

1. Open **Google Play Console** and select/create the app for package **`com.aistudio.maxassistant.kxmpzq`**.
2. Complete **App Integrity / Play App Signing** enrollment (standard for `.aab` uploads; Google holds the production **App signing key** and your `.jks` acts as the **Upload key**).
3. Go to **Testing → Internal testing → Create new release**.
4. Upload **`app-release.aab`** from the **`MAX-release-aab-signed`** GitHub Actions artifact.
5. Under **Testers**, create or select an email list of testers (including your test Gmail account) and save.
6. Copy the **How testers join your test** opt-in link after rolling out to Internal Testing.

---

## 5. Verify Play Integrity API Linkage & Signing SHA-256 (`max-ai-ff190`)

Play App Signing re-signs AABs before delivery to Play Store users, so **Firebase MUST have the Play App Signing SHA-256 fingerprint**, not just your local upload key!

1. **Copy Certificates from Google Play Console**:
   - Open **Play Console → Test and release (or Setup) → App integrity → App signing**.
   - Copy the **SHA-256 certificate fingerprint** under **App signing key certificate** (and optionally also the **Upload key certificate** SHA-256).
2. **Enable Play Integrity API in Google Cloud**:
   - Open Google Cloud Console for project **`max-ai-ff190`**.
   - Ensure **Google Play Integrity API** (`playintegrity.googleapis.com`) is **Enabled**.
3. **Link Play Console to Google Cloud Project**:
   - In **Play Console → Setup → App integrity → Play Integrity API**, link project **`max-ai-ff190`** (Google Cloud project number `828011938720`).
4. **Register SHA-256 & Play Integrity in Firebase Console (`max-ai-ff190`)**:
   - **Firebase Console → Project Settings → Your apps → `com.aistudio.maxassistant.kxmpzq`**: add the **Play App Signing SHA-256** (and Upload Key SHA-256).
   - **Firebase Console → Build → App Check → Apps → `com.aistudio.maxassistant.kxmpzq`**:
     - Register **Play Integrity** as the provider, pasting the **Play App Signing SHA-256** (verify TTL matches your needs; default 1 hour is standard).
     - Keep App Check **Enforced** for **Firebase AI Logic / Gemini Developer API** — do **not** unenforce App Check or register production debug tokens for users.

---

## 6. End-to-End Verification Checklist (Internal Testing Device)

On a physical Android device logged into an opted-in tester Google account (Play Integrity certified device):

1. Open the Play Console Internal Testing opt-in URL and accept the invite.
2. Download and install **MAX** directly from the **Google Play Store** listing (not via manual APK sideloading).
3. Launch MAX and complete runtime permissions (Microphone, Contacts, Notifications as needed).
4. **Confirm no Debug Token prompt appears**: No dialog, toast, snackbar, or error message should mention a Firebase App Check Debug Token.
5. **Test Firebase AI Logic (Gemini)**: Ask MAX a live question (e.g., *"Hello MAX, what can you do?"*) or test AI Image Studio and confirm a real response is returned without HTTP `401`/`403` App Check errors.
6. *(Optional Logcat verification if USB debugging is temporarily enabled on a non-rooted test device)*:
   - Confirm `AppCheckInit: PlayIntegrityAppCheckProviderFactory installed for release build (com.aistudio.maxassistant.kxmpzq).`
   - Confirm zero occurrences of `DebugAppCheckProviderFactory`.
