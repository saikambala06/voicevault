# VoiceVault for Android

VoiceVault saves original files to a private MongoDB-backed server, keeps them in folders, and finds them by typed or spoken search. The refreshed dashboard includes an AI-assisted search entry point and supports a broad set of speech locales offered by the phone's speech service. The “vault” wake word works like OK Google inside the app: saying “vault”, “hey vault”, “ok vault” or “hey VoiceVault” opens the assistant, and anything said after the phrase becomes the first command. It is on by default (adjustable in Settings), runs only while the signed-in app is visible, prefers on-device recognition, and stops when the app pauses or another voice sheet opens. Uploads and downloads are divided into checked 4 MiB pieces, send several pieces concurrently, and can resume after a connection drop. The server receives the original bytes—not a resized image, recompressed video, or lower-quality copy.

## Connect to a server

1. Deploy the backend in `../backend/` and configure `MONGODB_URI` in Vercel. See its README.
2. Install the APK and enter the Vercel project's main address (for example `my-vault.vercel.app`), or open the server's status page on the phone and tap **Open in the VoiceVault app**.
3. Create the first account promptly. It owns the vault. There is no email password-reset flow, so keep the password safe.

The app can also connect to an HTTP server on a private local network for development. It requires HTTPS for internet servers.

## Build

Requires JDK 17+, Android SDK Platform 36 and Gradle 8.14.3. Install the Android SDK and accept its licenses before building.

```sh
gradle :app:assembleDebug
```

The debug APK is `app/build/outputs/apk/debug/app-debug.apk`. To build the release APK:

```sh
gradle :app:assembleRelease
```

Without `keystore.properties`, Gradle signs the release build with the local debug key. That APK can be sideloaded, but it is not suitable for publishing on Google Play. For a distributable signing key, create a private keystore and put its details in `keystore.properties` (see `app/build.gradle.kts`); back up that key securely because future updates must use the same signing key. Never commit the keystore or its passwords.

Set `voicevault.server` in `gradle.properties` to prefill a server address in the build. Normally leave it empty and enter the address after installation.

## Privacy and original media

- The app asks for microphone permission when the mic is used or when you explicitly enable “Hey VoiceVault”. The wake listener is active only while the signed-in app is visible; it prefers Android on-device recognition and otherwise may use the phone’s speech service. It stops when the app is backgrounded or a voice sheet is open.
- It can ask for selected/all gallery access and permission to read photo location metadata. Without the latter, Android may omit GPS data from a photo. Photos not readable through a persistent picker grant are copied privately while they upload.
- Android's media capability declaration says VoiceVault supports HEVC and HDR, so Android does not make a lower-quality compatibility copy. The upload path reads original media directly.
- The app does not back up sign-in details. A session lasts up to a year on the server and can be revoked by changing the password.
- Previews are small JPEGs for browsing; they are separate from the original, which is what the app downloads, shares, and saves.
- Optional Gemini search is configured on the backend with `GEMINI_API_KEY`. It translates a query when local matching is uncertain; it receives only the query text. Matches are based on filenames, descriptions, folders, file types and dates, plus a built-in concept layer that links meanings across English, Hindi and Telugu: “god photos” also finds deities, temples and poojas, and “wedding videos” finds a pelli album. Gemini, when configured, additionally expands the phrase into translations and related words. Neither the concept layer nor Gemini inspects the contents of images or documents.

## Storage destinations

Downloads from the vault go to `VoiceVault/<folder>` in the phone's Pictures, Movies, Music or Downloads collection, based on file type. Uploads stay in their chosen server folder. Descriptions are searchable and work even if the filename or folder name does not.

## Tests

The backend's tests cover auth, folder ownership, exact bytes on large transfers, resumable uploads, paging, English/Telugu/Hindi voice-search parsing, deep concept search (“god photos” and friends), rename commands, optional Gemini query expansion, and safe assistant command classification including Hindi/Telugu folder commands. Run them from `../backend/` as described there. Android unit/UI tests can be run with `gradle :app:testDebugUnitTest`; a physical device is required to exercise camera, speech services and real gallery metadata end-to-end.
