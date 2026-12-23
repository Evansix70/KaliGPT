# KaliGPT FULL PRO — Android

This directory contains the Android app (Kotlin + Jetpack Compose, no Root).

## Status (scaffold)
The initial Android scaffold is in place:
- Jetpack Compose + Material 3 dark theme (orange/green accents)
- Bottom navigation: Chat, Analyzer, Scanner, Termux, Reports, Settings
- Termux screen includes an explicit-approval flow before sending a RUN_COMMAND intent
- Network/security config allows local HTTP backends for development (use HTTPS in production)

Screens are currently UI scaffolds; backend wiring (Retrofit + encrypted settings) is the next increment.

## Build locally
- Open the `android/` folder in Android Studio.
- Let Gradle sync and run the `app` configuration on a device/emulator (no root required).

## Build in CI
GitHub Actions workflow `.github/workflows/android-build.yml` installs the Android SDK + Gradle and runs `gradle assembleDebug`, then uploads the debug APK as an artifact.

## Notes
- Termux integration uses `com.termux.RUN_COMMAND` and requires the Termux app to be installed and configured to allow external commands. The app never executes commands itself.
- NetHunter Rootless can be used inside Termux; this app does not require device root.
