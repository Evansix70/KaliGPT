# KaliGPT FULL PRO — Android

This directory contains the Android app (Kotlin + Jetpack Compose, no Root).

## Status (complete)
The Android app implementation is in place:
- Jetpack Compose + Material 3 dark theme (orange/green accents)
- Bottom navigation: Chat, Analyzer, Scanner, Termux, Reports, Settings
- Retrofit + OkHttp + kotlinx.serialization client wired to the FastAPI backend
- `EncryptedSharedPreferences` for backend URL, backend API key, provider, model, and language
- Chat: bilingual (EN/SQ) with SSE streaming, persistent local history, **Stop** to cancel an in-flight stream, and display of the resolved provider/model + quota
- Settings: loads `/api/v1/config` + `/api/v1/models`, shows which providers have keys on the server, offers provider/model chips (including "Backend default"), and EN/SQ selection
- Analyzer: static code checks (PHP/Python/JS/HTML/CSS) with findings and recommendations
- Scanner: authorized, non-intrusive website checks with explicit confirmation checkbox
- Reports: backend report list, detail view, and share/export
- Termux screen includes an explicit-approval flow before sending a RUN_COMMAND intent
- Network/security config allows local HTTP backends for development (use HTTPS in production)

## Build locally
- Open the `android/` folder in Android Studio.
- Let Gradle sync and run the `app` configuration on a device/emulator (no root required).

## Build in CI
GitHub Actions workflow `.github/workflows/android-build.yml` installs the Android SDK + Gradle and runs `gradle assembleDebug`, then uploads the debug APK as an artifact.

## Notes
- Termux integration uses `com.termux.RUN_COMMAND` and requires the Termux app to be installed and configured to allow external commands. The app never executes commands itself.
- NetHunter Rootless can be used inside Termux; this app does not require device root.
