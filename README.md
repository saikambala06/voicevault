# VoiceVault

Android file vault with voice search and an optional voice assistant, backed by a MongoDB API designed for Vercel.

## Project files

- `VoiceVault-Android.apk` — installable Android 1.1 build (debug-signed; see `android/README.md` for publishing-signing setup).
- `android/` — Android Studio/Gradle project, including the assistant, voice UI, and foreground-only “vault” wake word listener.
- `backend/` — Vercel + MongoDB API, command classification endpoint, tests, and deployment instructions.
- `BUILD-VERIFICATION.md` — latest build and test results.

## Current status

The Android debug APK builds and its signature verifies; Android unit tests pass. The backend suite passes all 34 tests. The assistant supports voice/text commands for app search, navigation, and file/folder actions including creating, opening and renaming folders and renaming files. Destructive or sensitive actions require user confirmation. The wake word is on by default: say “vault”, “hey vault”, “ok vault” or “hey VoiceVault” to open the assistant from anywhere in the app, like OK Google; anything said after the phrase becomes the first command. It listens only while the signed-in app is visible, pauses when other voice input is active, and can be turned off in Settings. Android speech recognition depends on the phone’s speech service and language support.

Search now also works by meaning, not just by name: a built-in concept layer connects words across English, Hindi and Telugu, so “god photos” finds files saved as krishna.jpg, a Tirupati trip album, or a note about pooja and prasad—without any AI key. AI search/assistant interpretation is optional and requires `GEMINI_API_KEY`; when set, the search phrase is expanded more deeply (translations plus related everyday words, up to four variants) and the assistant classifier receives only the spoken command phrase. File contents and vault metadata are not sent to Gemini. The user must configure and deploy the backend; no production deployment has been made.

A production deployment needs a Vercel project and a MongoDB Atlas connection string configured as `MONGODB_URI`. See `backend/README.md`; do not put database credentials in this repository or the APK. On a fresh database, the first account to sign up owns the vault.

The app targets Android 36 (minimum Android 8.0/API 26). A real phone is required to test camera, microphone recognition, and location metadata against that device’s apps and permissions.
