-- A durable job queue for the AI calls, built on PostgreSQL.
--
-- An AI call takes 10-60 seconds and can fail for reasons that go away on
-- their own (rate limits, overload). Running it inside the HTTP request would
-- tie up a server thread, lose the work if the instance restarts, and give the
-- user a timeout instead of a retry. Instead the request inserts a row here
-- and returns at once; workers claim rows with FOR UPDATE SKIP LOCKED, so any
-- number of workers on any number of instances never pick the same task.
--
-- Lifecycle: queued -> running -> succeeded | failed, or queued -> cancelled.
-- A running task holds a lease (locked_until). If its worker dies, the lease
-- expires and another worker takes the task over.

CREATE TABLE ai_tasks (
    id              uuid          PRIMARY KEY,
    user_id         uuid          NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    job_id          uuid,
    type            varchar(20)   NOT NULL,
    status          varchar(12)   NOT NULL DEFAULT 'queued',
    payload         jsonb         NOT NULL,
    result          jsonb,
    error_code      varchar(40),
    error_message   varchar(500),
    attempts        integer       NOT NULL DEFAULT 0,
    max_attempts    integer       NOT NULL,
    run_after       timestamptz   NOT NULL,
    locked_by       varchar(100),
    locked_until    timestamptz,
    model           varchar(64),
    input_tokens    integer,
    output_tokens   integer,
    created_at      timestamptz   NOT NULL,
    started_at      timestamptz,
    finished_at     timestamptz,
    CONSTRAINT ai_tasks_job_fk FOREIGN KEY (job_id, user_id)
        REFERENCES job_applications (id, user_id) ON DELETE CASCADE,
    CONSTRAINT ai_tasks_type_valid
        CHECK (type IN ('extract_job', 'analyze_match', 'cover_letter')),
    CONSTRAINT ai_tasks_status_valid
        CHECK (status IN ('queued', 'running', 'succeeded', 'failed', 'cancelled')),
    CONSTRAINT ai_tasks_attempts_valid CHECK (attempts >= 0 AND max_attempts >= 1),
    CONSTRAINT ai_tasks_running_has_lease
        CHECK (status <> 'running' OR (locked_by IS NOT NULL AND locked_until IS NOT NULL))
);

-- Small partial indexes: they only contain the rows the workers look for.
CREATE INDEX ai_tasks_ready_idx ON ai_tasks (run_after, created_at) WHERE status = 'queued';
CREATE INDEX ai_tasks_lease_idx ON ai_tasks (locked_until) WHERE status = 'running';
CREATE INDEX ai_tasks_user_created_idx ON ai_tasks (user_id, created_at DESC);
CREATE INDEX ai_tasks_finished_idx ON ai_tasks (finished_at) WHERE finished_at IS NOT NULL;

-- Clicking "Analyze" twice must not pay for two analyses: at most one active
-- task of each type per job. Enqueueing uses ON CONFLICT against this index.
CREATE UNIQUE INDEX ai_tasks_one_active_per_job
    ON ai_tasks (job_id, type)
    WHERE status IN ('queued', 'running') AND job_id IS NOT NULL;
