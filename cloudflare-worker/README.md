# NOVA MUSIC — Cloudflare Cloud Streaming Backend

This Worker implements the complete **Spotify-like progressive audio streaming backend** for NOVA MUSIC using:
- **Cloudflare R2** (`MUSIC_BUCKET`): Stores authorized audio files (MP3, M4A, AAC, FLAC, OGG, OPUS, WAV) and cover artwork (JPG, PNG, WebP).
- **Cloudflare D1** (`MUSIC_DB`): Stores track metadata, artists, albums, publication status, play counts, and admin sessions.
- **Time-Limited Signed URLs** (`/api/stream/:id?exp=...&sig=...`): Serves progressive **HTTP Range (`206 Partial Content`)** streams directly from R2 so Media3 ExoPlayer and web browsers start playing immediately and seek smoothly without downloading the entire file.
- **Strict YouTube Separation**: Serves only rights-cleared audio uploaded by authorized admins. Never extracts YouTube audio.

## 1. Create Cloudflare Resources

```bash
cd cloudflare-worker

# 1. Create R2 bucket for audio files and cover images
npx wrangler r2 bucket create nova-music-audio

# 2. Create D1 database for catalog metadata
npx wrangler d1 create nova-music-db
```

Copy the returned `database_id` into `wrangler.toml` under `[[d1_databases]]`.

## 2. Run the D1 Migration

```bash
npx wrangler d1 execute nova-music-db --remote --file=./migrations/0001_tracks.sql
```

## 3. Configure Required Secrets (Never Commit These)

```bash
# Random secret for signing temporary stream URLs
npx wrangler secret put STREAM_SIGNING_SECRET

# Random secret for admin session integrity
npx wrangler secret put SESSION_SECRET
```

### Admin Account Bootstrap (pick ONE option)

- **Option A (Recommended for production):** Generate a PBKDF2 hash locally and store `ADMIN_EMAIL` + `ADMIN_PASSWORD_HASH` as Worker secrets.
- **Option B (First-run UI setup):** Temporarily set `ALLOW_ADMIN_SETUP = "true"` in `wrangler.toml`, deploy, create the single admin account via the Admin Studio UI, then set `ALLOW_ADMIN_SETUP = "false"` and redeploy.

## 4. Deploy the Worker

```bash
npx wrangler deploy
```

Update `PUBLIC_BASE_URL` and `ALLOWED_ORIGINS` in `wrangler.toml` to match your deployed Worker URL and website domain.

## 5. Connect the Android App

Set this **non-secret** HTTPS base URL as a Gradle property, GitHub Actions variable/secret, or environment variable when building Android:

```properties
NOVA_DISCOVER_PROVIDER=backend
NOVA_DISCOVER_BACKEND_URL=https://nova-music-streaming.<your-subdomain>.workers.dev
```

Do **not** put R2 keys, D1 credentials, `STREAM_SIGNING_SECRET`, or admin passwords inside the Android APK.
