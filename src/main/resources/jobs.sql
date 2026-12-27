CREATE TABLE IF NOT EXISTS analysis_jobs (
    id UUID PRIMARY KEY,
    submission_key VARCHAR(120) UNIQUE NOT NULL,
    input_json TEXT NOT NULL,
    state VARCHAR(12) NOT NULL DEFAULT 'QUEUED'
        CHECK (state IN ('QUEUED', 'RUNNING', 'DONE', 'FAILED')),
    attempts INTEGER NOT NULL DEFAULT 0,
    available_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    lease_until TIMESTAMPTZ,
    lease_token UUID,
    result_json TEXT,
    last_error TEXT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS analysis_jobs_ready
    ON analysis_jobs (state, available_at, created_at)
    WHERE state = 'QUEUED';
CREATE INDEX IF NOT EXISTS analysis_jobs_lease
    ON analysis_jobs (lease_until)
    WHERE state = 'RUNNING';
