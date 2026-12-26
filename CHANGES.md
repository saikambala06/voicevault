# What changed in this update

Three upgrades, all backward compatible: an OK-Google-style wake word, a deep
(meaning-based) search upgrade, and voice control for creating, renaming and
deleting folders and files.

## 1. Say "vault" to open the assistant (like OK Google)

- `android/.../voice/WakePhrases.kt` (new) — the wake-phrase detector. Saying
  **vault**, **hey vault**, **ok vault**, **okay vault**, **hello vault**,
  **open vault**, **voice vault**, **voicevault** or the older **hey VoiceVault**
  opens the assistant while the app is on screen. Anything said after the phrase
  becomes the assistant's first command ("vault find god photos" runs that search
  immediately; "vault" alone opens and starts listening).
- `WakeWordListener.kt` now uses that detector instead of only "Hey VoiceVault".
- The wake word is **on by default** (Settings > Voice has the switch), still
  listens only while the signed-in app is visible, and still pauses whenever a
  voice sheet or another voice feature is using the microphone.
- Settings, assistant header and greeting texts were updated to teach this.

## 2. Deep AI search: find by meaning, not just by name

- `backend/src/concepts.js` (new) — a curated concept layer linking ~600 everyday
  words across **English, Hindi and Telugu**: god/deities (krishna, ganesha,
  tirupati, mandir, पूजा, గుడి...), family, wedding (pelli, शादी), festivals
  (diwali, batukamma, sankranti, ईद), trips, food, nature, documents (aadhaar,
  आधार, ఆధార్), house, study, work, vehicles, pets and health.
- `backend/src/search.js` — search now matches **meanings**: "god photos" finds
  `krishna.jpg`, a *Tirupati yatra* folder, and a note saying "pooja and prasad",
  with an explanatory note: "Deep search also matched krishna, temple...". Exact
  name matches still rank first, short synonyms only match exactly (so "ram"
  never drags in "Ramesh"), and the file type you asked for is respected.
- `backend/src/ai-query.js` — with `GEMINI_API_KEY` set, the optional AI fallback
  now does a **deeper expansion**: up to 4 variants combining faithful
  translations *and* related words a file would realistically carry
  ("god photos" → "krishna temple", "puja darshan"). Only the phrase is sent;
  file names, notes and contents never leave your server.
- `voice-query.js` — "vault", "voicevault" and "assistant" are now treated as
  filler words so saying them before a search never pollutes results.
- Android `SearchResult` model and the search/assistant screens surface the new
  deep-search notes; the search examples now include "God photos".

## 3. Voice commands for folders and files (create / edit / rename / delete)

- `backend/src/assistant.js` — new allow-listed actions **rename_folder** and
  **rename_file** (with a `newName` field), wired into both the Gemini
  classification and the offline local parser. The local parser now also
  understands Hindi and Telugu folder commands:
  - "folder God Photos banao" / "God Photos naam ka folder banao" → create
  - "Family folder kholo" / "kholo folder Family" → open
  - "folder Old Stuff hatao" → delete (with confirmation, as always)
  - "rename folder Trips to Travel 2027" → rename
  - "rename the file beach.jpg to sunset.jpg" → rename file
- `AssistantScreen.kt` performs the renames (folders immediately, single-file
  renames immediately, multiple matches guided to the file details), with clear
  replies when a name is missing or nothing matches.
- Deleting, moving and downloading still always ask first.

## Also in this update

- `backend/src/db.js` — the Vercel database-pool hook is now attached only when
  actually running on Vercel, which fixes a hang with local test databases.
- `backend/run-tests.mjs` (dev only) — a tiny runner that starts a disposable
  MongoDB and runs the whole suite in one process.

## Tests

- Backend: **34 passed, 0 failed** (was 26). New suites:
  - `test/deep-search.test.js` — "god photos" finds krishna/temple/pooja files,
    works in Telugu and Hindi, exact matches outrank concept matches, types are
    respected, "ram" does not match "Ramesh".
  - `test/assistant.test.js` — rename routing plus Hindi/Telugu folder commands.
  - `test/ai.test.js` — deeper bounded expansion (4 variants), privacy checks.
- Android: wake-phrase detection is covered by a new JVM unit test
  (`FormatAndSessionTest`), verified against 13 spoken cases with the real Kotlin
  compiler.

## How to get it on your phone

The included `VoiceVault-Android.apk` is the previous 1.1 build. After these
source changes, rebuild and reinstall:

1. Open the `android/` project in Android Studio and run the app on your phone
   (or `gradle :app:assembleDebug`, then install the new APK).
2. Redeploy `backend/` to Vercel (or `npm run dev` locally) so the new search and
   rename endpoints are live; no database migration is needed.
3. Optional: set `GEMINI_API_KEY` on the server for the deepest AI expansion.
   Deep concept search works without it.
