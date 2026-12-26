# VoiceVault server

VoiceVault is a private file vault: an Android app saves files into folders, and lets you search them by name, description, type, and date—including by voice. This server runs as a Vercel Function and stores accounts, folders and original file bytes in MongoDB Atlas GridFS.

## Before deploying

1. Create a MongoDB Atlas database. A free M0 cluster is enough to try the app, but its 512 MB is quickly used by original videos. For meaningful storage, plan a larger cluster.
2. Allow Vercel to reach the cluster. The Atlas–Vercel Marketplace integration configures the connection string and network access automatically; otherwise allow Vercel's outbound connections using an appropriate Atlas network-access setup.
3. Deploy this directory to Vercel. The project uses the Mumbai (`bom1`) function region. Keep the MongoDB cluster near that region for lower latency, or change `regions` in `vercel.json` before the first deployment.
4. Set `MONGODB_URI` in the Vercel project's **Production** environment variables, then deploy. The connection string must name the cluster and include an account allowed to create collections and indexes. Do not put it in the Android app or in source control.
5. Visit the deployment's root page. It reports whether MongoDB is reachable and offers an **Open in VoiceVault** link.

Optional server environment variables:

| Variable | Meaning |
|---|---|
| `MONGODB_URI` | Required Atlas connection URI. |
| `MONGODB_DB` | Database name; defaults to `voicevault`. |
| `JWT_SECRET` | Optional, stable secret for signing 365-day sessions. If unset, the server creates one in MongoDB. If you set it, use a long random secret and keep it stable between deployments. |
| `STORAGE_LIMIT_MB` | Optional per-vault limit in MB. Unset or non-positive means no application-level limit. |
| `GEMINI_API_KEY` | Optional Google AI Studio key. When local search finds no useful match, a 1.5-second deep-expansion fallback sends only the spoken/typed phrase and returns up to four variants: faithful translations plus everyday words a matching file would plausibly carry (“god photos” → “krishna temple”, “puja darshan”). File metadata stays on this server. If unset or unavailable, the built-in concept layer and local search still work. |

## First use

The first account created on a new server owns the vault. Register it promptly. Sign-ups are closed afterward unless the owner turns them on in Settings. Keep the owner's password safe: there is no email-based password reset. The owner can change the password while signed in.

## Local development

Requires Node.js 24 and a MongoDB server. From this directory:

```sh
npm install
export MONGODB_URI='mongodb://127.0.0.1:27017/voicevault'
npm run dev
```

The API is at `http://localhost:3000/api`; the status page is at `http://localhost:3000/`.

For optional multilingual AI search, set `GEMINI_API_KEY` in the local environment (or Vercel). The provider may process the query text; file metadata and file contents are not sent to it. Without the key, VoiceVault uses its local matching and transliteration rules.

Run tests against an empty disposable database (the API tests drop `voicevault_test` before running):

```sh
MONGODB_URI='mongodb://127.0.0.1:27017/voicevault_test' npm test
```

No MongoDB installed? `npm run test:local` starts a throwaway in-memory MongoDB
(the `mongodb-memory-server` dev dependency, downloaded once) and runs the same
suite in one process. Do not use the in-memory server for the app itself; run
`npm run dev` with a real database for that.

## API overview

All app routes are under `/api`. `GET /health` is public and always returns JSON, including a human-readable diagnosis if MongoDB is not ready. Registration and login are public; all other endpoints need `Authorization: Bearer <token>`.

- `POST /auth/register`, `POST /auth/login`, `GET /me`, `POST /auth/password`, `PATCH /settings`
- `GET /folders`, `POST /folders`, `PATCH /folders/:id`, `DELETE /folders/:id`
- `POST /uploads`, `PUT /uploads/:id/chunks/:n`, `POST /uploads/:id/complete`
- `GET /files`, `GET /files/:id`, `PATCH /files/:id`, `DELETE /files/:id`, `POST /files/bulk`
- `GET /files/:id/content` streams the exact original bytes and supports HTTP byte ranges.
- `GET /search?q=...&tz=...` accepts up to five repeated `q` parameters, with the best speech-recognition guess first. Time zone is minutes ahead of UTC. Matching checks names, notes, folders, types and dates, and also a built-in concept layer that links meanings across English, Hindi and Telugu (so “god photos” matches krishna.jpg or a Tirupati album); the reply notes which related words matched (`related`) and whether the search loosened a condition. An optional Gemini deep-expansion fallback is attempted only when local search returns no useful match; it has a short timeout and never blocks search when unavailable.
- `POST /assistant/command` maps a phrase to an allow-listed app action: search, navigation, add files, folder operations (create, open, rename, delete), file actions (rename, delete, download, move) or help. The model receives only the phrase; without a key a local parser covers common English, Hindi and Telugu commands (“folder God Photos banao”, “Family folder kholo”, “folder Old Stuff hatao”). The Android client confirms file deletion, moving and downloading before it performs them.

Uploads are divided into 4 MiB pieces, below Vercel's request-size limit. MongoDB stores the pieces in GridFS; SHA-256 checks catch damaged transfers. The app verifies the whole original again before marking an upload or download complete. Photos and videos are never resized, recompressed or transcoded by VoiceVault.

For full endpoint semantics and response shapes, see `test/api.test.js` and the route files under `src/`.

## Important limits

This is a personal vault service, not a public file-hosting CDN. Vercel functions are request/compute limited; this design avoids large single requests by moving pieces and streams files out. Atlas storage and transfer costs still apply. Keep the cluster's data, indexes and backups within the storage tier you chose.
