-- Step 2: speech-to-text. One transcript per media file; segments keep Whisper's timestamps (seconds).
CREATE TABLE transcripts (
    id UUID PRIMARY KEY,
    video_id UUID NOT NULL UNIQUE REFERENCES videos (id) ON DELETE CASCADE,
    status VARCHAR(20) NOT NULL,
    requested_language VARCHAR(8),
    detected_language VARCHAR(40),
    segments JSONB,
    error TEXT,
    model VARCHAR(60),
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL
);
