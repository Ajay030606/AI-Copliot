CREATE TABLE users (
    id            UUID PRIMARY KEY,
    email         VARCHAR(255) NOT NULL UNIQUE,
    password_hash VARCHAR(255) NOT NULL,
    display_name  VARCHAR(120) NOT NULL,
    created_at    TIMESTAMPTZ  NOT NULL,
    updated_at    TIMESTAMPTZ  NOT NULL
);

CREATE TABLE projects (
    id          UUID PRIMARY KEY,
    owner_id    UUID         NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    name        VARCHAR(160) NOT NULL,
    description TEXT,
    width       INT          NOT NULL,
    height      INT          NOT NULL,
    frame_rate  DOUBLE PRECISION NOT NULL,
    status      VARCHAR(32)  NOT NULL,
    created_at  TIMESTAMPTZ  NOT NULL,
    updated_at  TIMESTAMPTZ  NOT NULL
);
CREATE INDEX idx_projects_owner ON projects (owner_id);

CREATE TABLE videos (
    id                UUID PRIMARY KEY,
    project_id        UUID         NOT NULL REFERENCES projects (id) ON DELETE CASCADE,
    original_filename VARCHAR(255) NOT NULL,
    storage_key       VARCHAR(255) NOT NULL UNIQUE,
    content_type      VARCHAR(120) NOT NULL,
    size_bytes        BIGINT       NOT NULL,
    duration_ms       BIGINT,
    width             INT,
    height            INT,
    created_at        TIMESTAMPTZ  NOT NULL,
    updated_at        TIMESTAMPTZ  NOT NULL
);
CREATE INDEX idx_videos_project ON videos (project_id);

CREATE TABLE timeline_tracks (
    id         UUID PRIMARY KEY,
    project_id UUID        NOT NULL REFERENCES projects (id) ON DELETE CASCADE,
    name       VARCHAR(60) NOT NULL,
    track_type VARCHAR(16) NOT NULL,
    position   INT         NOT NULL,
    muted      BOOLEAN     NOT NULL DEFAULT FALSE,
    locked     BOOLEAN     NOT NULL DEFAULT FALSE,
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL
);
CREATE INDEX idx_tracks_project ON timeline_tracks (project_id);

CREATE TABLE timeline_clips (
    id           UUID PRIMARY KEY,
    track_id     UUID        NOT NULL REFERENCES timeline_tracks (id) ON DELETE CASCADE,
    video_id     UUID        REFERENCES videos (id) ON DELETE CASCADE,
    start_ms     BIGINT      NOT NULL,
    duration_ms  BIGINT      NOT NULL,
    source_in_ms BIGINT      NOT NULL DEFAULT 0,
    created_at   TIMESTAMPTZ NOT NULL,
    updated_at   TIMESTAMPTZ NOT NULL
);
CREATE INDEX idx_clips_track ON timeline_clips (track_id);

CREATE TABLE effects (
    id          UUID PRIMARY KEY,
    project_id  UUID        NOT NULL REFERENCES projects (id) ON DELETE CASCADE,
    clip_id     UUID        REFERENCES timeline_clips (id) ON DELETE CASCADE,
    effect_type VARCHAR(64) NOT NULL,
    parameters  JSONB       NOT NULL DEFAULT '{}'::jsonb,
    start_ms    BIGINT      NOT NULL,
    end_ms      BIGINT,
    created_at  TIMESTAMPTZ NOT NULL,
    updated_at  TIMESTAMPTZ NOT NULL
);
CREATE INDEX idx_effects_project ON effects (project_id);

CREATE TABLE editing_commands (
    id             UUID PRIMARY KEY,
    project_id     UUID        NOT NULL REFERENCES projects (id) ON DELETE CASCADE,
    user_id        UUID        NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    command_text   TEXT        NOT NULL,
    status         VARCHAR(24) NOT NULL,
    status_message TEXT,
    created_at     TIMESTAMPTZ NOT NULL,
    updated_at     TIMESTAMPTZ NOT NULL
);
CREATE INDEX idx_commands_project ON editing_commands (project_id);

CREATE TABLE project_versions (
    id             UUID PRIMARY KEY,
    project_id     UUID        NOT NULL REFERENCES projects (id) ON DELETE CASCADE,
    created_by     UUID        NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    version_number INT         NOT NULL,
    note           VARCHAR(255),
    snapshot       JSONB       NOT NULL,
    created_at     TIMESTAMPTZ NOT NULL,
    updated_at     TIMESTAMPTZ NOT NULL,
    UNIQUE (project_id, version_number)
);
