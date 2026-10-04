-- The tracker itself: CV versions, job applications, their status history,
-- the latest match analysis and the latest cover letter per job.
--
-- Every row carries user_id, and every reference between two user-owned rows
-- is a composite foreign key on (id, user_id). That makes it impossible, at the
-- database level, for one user's job to point at another user's CV — even if
-- a bug in the application tried to.

CREATE TABLE cvs (
    id          uuid         PRIMARY KEY,
    user_id     uuid         NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    label       varchar(80)  NOT NULL,
    filename    varchar(255) NOT NULL,
    text        text         NOT NULL,
    text_hash   varchar(64)  NOT NULL,
    health      jsonb        NOT NULL,
    is_default  boolean      NOT NULL DEFAULT false,
    created_at  timestamptz  NOT NULL,
    updated_at  timestamptz  NOT NULL,
    version     bigint       NOT NULL DEFAULT 0,
    CONSTRAINT cvs_id_user_key UNIQUE (id, user_id),
    CONSTRAINT cvs_text_length CHECK (char_length(text) <= 60000)
);

CREATE INDEX cvs_user_created_idx ON cvs (user_id, created_at);
-- At most one default CV per user.
CREATE UNIQUE INDEX cvs_one_default_per_user ON cvs (user_id) WHERE is_default;

CREATE TABLE job_applications (
    id              uuid             PRIMARY KEY,
    user_id         uuid             NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    company         varchar(120)     NOT NULL DEFAULT '',
    role            varchar(160)     NOT NULL DEFAULT '',
    location        varchar(120)     NOT NULL DEFAULT '',
    work_mode       varchar(10)      NOT NULL DEFAULT '',
    salary          varchar(80)      NOT NULL DEFAULT '',
    seniority       varchar(10)      NOT NULL DEFAULT '',
    link            varchar(1000)    NOT NULL DEFAULT '',
    contact         varchar(200)     NOT NULL DEFAULT '',
    notes           text             NOT NULL DEFAULT '',
    description     text             NOT NULL DEFAULT '',
    language        varchar(5)       NOT NULL DEFAULT '',
    status          varchar(12)      NOT NULL,
    sort_order      double precision NOT NULL,
    applied_on      date,
    follow_up_on    date,
    cv_id           uuid,
    created_at      timestamptz      NOT NULL,
    updated_at      timestamptz      NOT NULL,
    version         bigint           NOT NULL DEFAULT 0,
    CONSTRAINT job_applications_id_user_key UNIQUE (id, user_id),
    -- Deleting a CV only clears the reference (PostgreSQL 15+ column list).
    CONSTRAINT job_applications_cv_fk FOREIGN KEY (cv_id, user_id)
        REFERENCES cvs (id, user_id) ON DELETE SET NULL (cv_id),
    CONSTRAINT job_applications_has_title CHECK (company <> '' OR role <> ''),
    CONSTRAINT job_applications_status_valid
        CHECK (status IN ('saved', 'applied', 'interview', 'offer', 'rejected')),
    CONSTRAINT job_applications_work_mode_valid
        CHECK (work_mode IN ('', 'remote', 'hybrid', 'onsite')),
    CONSTRAINT job_applications_seniority_valid
        CHECK (seniority IN ('', 'intern', 'junior', 'mid', 'senior', 'lead')),
    CONSTRAINT job_applications_notes_length CHECK (char_length(notes) <= 20000),
    CONSTRAINT job_applications_description_length CHECK (char_length(description) <= 40000)
);

-- Serves the board query: one user's cards, grouped by column, in order.
CREATE INDEX job_applications_board_idx ON job_applications (user_id, status, sort_order);

CREATE TABLE job_status_history (
    id          bigint       GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    job_id      uuid         NOT NULL,
    user_id     uuid         NOT NULL,
    status      varchar(12)  NOT NULL,
    changed_at  timestamptz  NOT NULL,
    CONSTRAINT job_status_history_job_fk FOREIGN KEY (job_id, user_id)
        REFERENCES job_applications (id, user_id) ON DELETE CASCADE,
    CONSTRAINT job_status_history_status_valid
        CHECK (status IN ('saved', 'applied', 'interview', 'offer', 'rejected'))
);

CREATE INDEX job_status_history_job_idx ON job_status_history (job_id, changed_at);

-- The latest analysis of a job. The result is the verified, scored output
-- (see com.candor.matching); the two hashes record exactly which CV text and
-- which job ad it was computed from, so the app can tell when it is out of date.
CREATE TABLE job_analyses (
    job_id         uuid         PRIMARY KEY,
    user_id        uuid         NOT NULL,
    cv_id          uuid,
    cv_label       varchar(80)  NOT NULL,
    language       varchar(5)   NOT NULL,
    score          integer      NOT NULL,
    band           varchar(10)  NOT NULL,
    result         jsonb        NOT NULL,
    cv_text_hash   varchar(64)  NOT NULL,
    job_text_hash  varchar(64)  NOT NULL,
    created_at     timestamptz  NOT NULL,
    CONSTRAINT job_analyses_job_fk FOREIGN KEY (job_id, user_id)
        REFERENCES job_applications (id, user_id) ON DELETE CASCADE,
    CONSTRAINT job_analyses_cv_fk FOREIGN KEY (cv_id, user_id)
        REFERENCES cvs (id, user_id) ON DELETE SET NULL (cv_id),
    CONSTRAINT job_analyses_score_range CHECK (score BETWEEN 0 AND 100),
    CONSTRAINT job_analyses_band_valid CHECK (band IN ('strong', 'good', 'fair', 'weak'))
);

CREATE INDEX job_analyses_user_idx ON job_analyses (user_id);

CREATE TABLE cover_letters (
    job_id             uuid          PRIMARY KEY,
    user_id            uuid          NOT NULL,
    cv_id              uuid,
    subject            varchar(300)  NOT NULL DEFAULT '',
    body               text          NOT NULL,
    options            jsonb         NOT NULL,
    unchecked_numbers  jsonb         NOT NULL DEFAULT '[]',
    created_at         timestamptz   NOT NULL,
    updated_at         timestamptz   NOT NULL,
    version            bigint        NOT NULL DEFAULT 0,
    CONSTRAINT cover_letters_job_fk FOREIGN KEY (job_id, user_id)
        REFERENCES job_applications (id, user_id) ON DELETE CASCADE,
    CONSTRAINT cover_letters_cv_fk FOREIGN KEY (cv_id, user_id)
        REFERENCES cvs (id, user_id) ON DELETE SET NULL (cv_id),
    CONSTRAINT cover_letters_body_length CHECK (char_length(body) <= 20000)
);

CREATE INDEX cover_letters_user_idx ON cover_letters (user_id);
