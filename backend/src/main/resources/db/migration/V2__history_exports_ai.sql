CREATE TABLE timeline_operations (
    id           UUID PRIMARY KEY,
    project_id   UUID         NOT NULL REFERENCES projects (id) ON DELETE CASCADE,
    seq          BIGINT       NOT NULL,
    label        VARCHAR(160) NOT NULL,
    before_state JSONB        NOT NULL,
    after_state  JSONB        NOT NULL,
    undone       BOOLEAN      NOT NULL DEFAULT FALSE,
    created_at   TIMESTAMPTZ  NOT NULL,
    updated_at   TIMESTAMPTZ  NOT NULL,
    UNIQUE (project_id, seq)
);

CREATE TABLE export_jobs (
    id          UUID PRIMARY KEY,
    project_id  UUID             NOT NULL REFERENCES projects (id) ON DELETE CASCADE,
    user_id     UUID             NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    status      VARCHAR(16)      NOT NULL,
    progress    DOUBLE PRECISION NOT NULL DEFAULT 0,
    duration_ms BIGINT           NOT NULL,
    output_key  VARCHAR(255),
    size_bytes  BIGINT,
    error       TEXT,
    created_at  TIMESTAMPTZ      NOT NULL,
    updated_at  TIMESTAMPTZ      NOT NULL
);
CREATE INDEX idx_exports_project ON export_jobs (project_id);

ALTER TABLE editing_commands ADD COLUMN interpretation JSONB;
