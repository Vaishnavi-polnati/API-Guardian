CREATE TABLE projects (
    id             BIGSERIAL PRIMARY KEY,
    name           VARCHAR(120) NOT NULL UNIQUE,
    repo_full_name VARCHAR(200),               -- "owner/repo"
    spec_path      VARCHAR(300) DEFAULT 'openapi.yaml',
    default_branch VARCHAR(100) DEFAULT 'main',
    fail_on        VARCHAR(20) NOT NULL DEFAULT 'BREAKING',
    created_at     TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE spec_versions (
    id            BIGSERIAL PRIMARY KEY,
    project_id    BIGINT NOT NULL REFERENCES projects(id) ON DELETE CASCADE,
    version_label VARCHAR(60),                 -- info.version from the spec
    git_sha       VARCHAR(64),
    branch        VARCHAR(200),
    spec_hash     CHAR(64) NOT NULL,           -- SHA-256 of content
    content       TEXT NOT NULL,
    created_at    TIMESTAMPTZ NOT NULL DEFAULT now(),
    UNIQUE (project_id, spec_hash)
);
CREATE INDEX idx_spec_versions_project ON spec_versions(project_id, created_at DESC);

CREATE TABLE consumers (
    id            BIGSERIAL PRIMARY KEY,
    project_id    BIGINT NOT NULL REFERENCES projects(id) ON DELETE CASCADE,
    name          VARCHAR(120) NOT NULL,
    owner_email   VARCHAR(200),
    description   TEXT,
    created_at    TIMESTAMPTZ NOT NULL DEFAULT now(),
    UNIQUE (project_id, name)
);

CREATE TABLE consumer_usages (
    id            BIGSERIAL PRIMARY KEY,
    consumer_id   BIGINT NOT NULL REFERENCES consumers(id) ON DELETE CASCADE,
    http_method   VARCHAR(10) NOT NULL,
    path          VARCHAR(300) NOT NULL,
    direction     VARCHAR(10) NOT NULL,        -- REQUEST | RESPONSE
    field_path    VARCHAR(300),                -- NULL = whole endpoint
    UNIQUE (consumer_id, http_method, path, direction, field_path)
);

CREATE TABLE analysis_runs (
    id                BIGSERIAL PRIMARY KEY,
    project_id        BIGINT NOT NULL REFERENCES projects(id) ON DELETE CASCADE,
    -- no cascade here: NO ACTION is checked after the project delete has removed both sides
    base_version_id   BIGINT NOT NULL REFERENCES spec_versions(id),
    head_version_id   BIGINT NOT NULL REFERENCES spec_versions(id),
    pr_number         INT,
    status            VARCHAR(20) NOT NULL,    -- QUEUED|RUNNING|COMPLETED|FAILED
    suggested_bump    VARCHAR(10),             -- MAJOR|MINOR|PATCH|NONE
    breaking_count    INT NOT NULL DEFAULT 0,
    risky_count       INT NOT NULL DEFAULT 0,
    safe_count        INT NOT NULL DEFAULT 0,
    passed            BOOLEAN,
    error_message     TEXT,
    warnings          TEXT,                    -- newline separated
    fail_on           VARCHAR(20) NOT NULL,
    base_version      TEXT,
    head_version      TEXT,
    suggested_version TEXT,
    created_at        TIMESTAMPTZ NOT NULL DEFAULT now(),
    completed_at      TIMESTAMPTZ
);
CREATE INDEX idx_runs_project ON analysis_runs(project_id, created_at DESC);

CREATE TABLE detected_changes (
    id            BIGSERIAL PRIMARY KEY,
    run_id        BIGINT NOT NULL REFERENCES analysis_runs(id) ON DELETE CASCADE,
    change_type   VARCHAR(60) NOT NULL,
    severity      VARCHAR(10) NOT NULL,
    direction     VARCHAR(10),
    http_method   VARCHAR(10),
    -- TEXT: nested field paths from recursive schemas exceed any fixed length
    path          TEXT,
    location      TEXT,
    field_path    TEXT,
    old_value     TEXT,
    new_value     TEXT,
    message       TEXT NOT NULL,
    affected_consumers TEXT                    -- comma separated names
);
CREATE INDEX idx_changes_run ON detected_changes(run_id);

CREATE TABLE api_keys (
    id          BIGSERIAL PRIMARY KEY,
    project_id  BIGINT NOT NULL REFERENCES projects(id) ON DELETE CASCADE,
    key_hash    CHAR(64) NOT NULL UNIQUE,      -- store only the hash
    label       VARCHAR(100),
    created_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    revoked     BOOLEAN NOT NULL DEFAULT FALSE
);
