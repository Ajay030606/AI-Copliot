ALTER TABLE videos ADD COLUMN status VARCHAR(16) NOT NULL DEFAULT 'READY';
ALTER TABLE videos ADD COLUMN thumbnail_key VARCHAR(255);
ALTER TABLE videos ADD COLUMN video_codec VARCHAR(40);
ALTER TABLE timeline_tracks ADD COLUMN label VARCHAR(60);

UPDATE timeline_tracks SET name = 'V3' WHERE track_type = 'OVERLAY' AND name = 'V2';

INSERT INTO timeline_tracks (id, project_id, name, track_type, position, muted, locked, created_at, updated_at)
SELECT gen_random_uuid(), p.id, 'V2', 'VIDEO', 99, FALSE, FALSE, now(), now() FROM projects p
WHERE NOT EXISTS (SELECT 1 FROM timeline_tracks t WHERE t.project_id = p.id AND t.name = 'V2');

INSERT INTO timeline_tracks (id, project_id, name, track_type, position, muted, locked, created_at, updated_at)
SELECT gen_random_uuid(), p.id, 'A3', 'AUDIO', 99, FALSE, FALSE, now(), now() FROM projects p
WHERE NOT EXISTS (SELECT 1 FROM timeline_tracks t WHERE t.project_id = p.id AND t.name = 'A3');

UPDATE timeline_tracks SET
  position = CASE name WHEN 'T1' THEN 0 WHEN 'V3' THEN 1 WHEN 'V2' THEN 2 WHEN 'V1' THEN 3
                       WHEN 'A1' THEN 4 WHEN 'A2' THEN 5 WHEN 'A3' THEN 6 ELSE position END,
  label = CASE name WHEN 'T1' THEN 'Text & Captions' WHEN 'V3' THEN 'Effects & Overlays' WHEN 'V2' THEN 'Secondary Video'
                    WHEN 'V1' THEN 'Main Video' WHEN 'A1' THEN 'Original Audio' WHEN 'A2' THEN 'Background Music'
                    WHEN 'A3' THEN 'Sound Effects' ELSE name END;
