-- NOVA MUSIC Cloud Streaming Database Schema (Cloudflare D1 / SQLite)
-- Strictly metadata only; binary audio & cover artwork live in Cloudflare R2.

CREATE TABLE IF NOT EXISTS tracks (
    id TEXT PRIMARY KEY,
    title TEXT NOT NULL,
    artist TEXT NOT NULL,
    artist_id TEXT NOT NULL,
    album TEXT NOT NULL DEFAULT 'Single',
    album_id TEXT NOT NULL,
    genre TEXT NOT NULL DEFAULT 'Music',
    duration_ms INTEGER NOT NULL DEFAULT 0,
    release_date TEXT,
    status TEXT NOT NULL DEFAULT 'published' CHECK (status IN ('draft', 'published', 'disabled')),
    audio_r2_key TEXT NOT NULL,
    audio_mime_type TEXT NOT NULL DEFAULT 'audio/mpeg',
    audio_size_bytes INTEGER NOT NULL DEFAULT 0,
    cover_r2_key TEXT,
    cover_mime_type TEXT,
    license_label TEXT NOT NULL DEFAULT 'Authorized Stream',
    is_download_allowed INTEGER NOT NULL DEFAULT 0,
    rights_confirmed INTEGER NOT NULL DEFAULT 1,
    play_count INTEGER NOT NULL DEFAULT 0,
    created_at TEXT NOT NULL,
    updated_at TEXT NOT NULL,
    published_at TEXT
);

CREATE INDEX IF NOT EXISTS idx_tracks_status_published
    ON tracks (status, published_at DESC, created_at DESC);

CREATE INDEX IF NOT EXISTS idx_tracks_status_popular
    ON tracks (status, play_count DESC, created_at DESC);

CREATE INDEX IF NOT EXISTS idx_tracks_artist_id
    ON tracks (artist_id, status);

CREATE INDEX IF NOT EXISTS idx_tracks_album_id
    ON tracks (album_id, status);

CREATE INDEX IF NOT EXISTS idx_tracks_genre
    ON tracks (genre, status);

CREATE TABLE IF NOT EXISTS admin_accounts (
    id TEXT PRIMARY KEY,
    email TEXT NOT NULL UNIQUE,
    password_hash TEXT NOT NULL,
    created_at TEXT NOT NULL,
    updated_at TEXT NOT NULL
);

CREATE TABLE IF NOT EXISTS admin_sessions (
    token_hash TEXT PRIMARY KEY,
    admin_id TEXT NOT NULL,
    email TEXT NOT NULL,
    created_at INTEGER NOT NULL,
    expires_at INTEGER NOT NULL,
    FOREIGN KEY (admin_id) REFERENCES admin_accounts(id) ON DELETE CASCADE
);

CREATE INDEX IF NOT EXISTS idx_admin_sessions_exp
    ON admin_sessions (expires_at);
