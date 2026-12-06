-- Non-destructive per-clip playback properties (source files are never modified).
ALTER TABLE timeline_clips ADD COLUMN speed DOUBLE PRECISION NOT NULL DEFAULT 1;
ALTER TABLE timeline_clips ADD COLUMN reversed BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE timeline_clips ADD COLUMN volume DOUBLE PRECISION NOT NULL DEFAULT 1;

-- AI command workflow: validated proposal awaiting approval, and which engine produced it.
ALTER TABLE editing_commands ADD COLUMN proposal JSONB;
ALTER TABLE editing_commands ADD COLUMN engine VARCHAR(40);

CREATE INDEX IF NOT EXISTS idx_effects_clip ON effects (clip_id);
