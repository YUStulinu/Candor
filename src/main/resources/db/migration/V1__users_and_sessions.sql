-- Accounts and HTTP sessions.
--
-- Emails are stored normalized (trimmed, lower-case) so the unique index is
-- also a case-insensitive one. Password hashes carry their algorithm prefix
-- ("{argon2@SpringSecurity_v5_8}..."), which lets the hashing parameters be
-- raised later and old hashes upgraded transparently on the next login.

CREATE TABLE users (
    id                    uuid         PRIMARY KEY,
    email                 varchar(254) NOT NULL,
    password_hash         varchar(255) NOT NULL,
    display_name          varchar(80)  NOT NULL,
    failed_login_attempts integer      NOT NULL DEFAULT 0,
    locked_until          timestamptz,
    created_at            timestamptz  NOT NULL,
    updated_at            timestamptz  NOT NULL,
    version               bigint       NOT NULL DEFAULT 0,
    CONSTRAINT users_email_normalized CHECK (email = lower(btrim(email))),
    CONSTRAINT users_failed_attempts_non_negative CHECK (failed_login_attempts >= 0)
);

CREATE UNIQUE INDEX users_email_key ON users (email);

-- Spring Session JDBC schema (spring-session-jdbc 4.x, schema-postgresql.sql).
-- Sessions live in the database, so any number of app instances can serve the
-- same user, and a password change can revoke every other session.

CREATE TABLE spring_session (
    primary_id            char(36)     NOT NULL,
    session_id            char(36)     NOT NULL,
    creation_time         bigint       NOT NULL,
    last_access_time      bigint       NOT NULL,
    max_inactive_interval integer      NOT NULL,
    expiry_time           bigint       NOT NULL,
    principal_name        varchar(100),
    CONSTRAINT spring_session_pk PRIMARY KEY (primary_id)
);

CREATE UNIQUE INDEX spring_session_ix1 ON spring_session (session_id);
CREATE INDEX spring_session_ix2 ON spring_session (expiry_time);
CREATE INDEX spring_session_ix3 ON spring_session (principal_name);

CREATE TABLE spring_session_attributes (
    session_primary_id char(36)     NOT NULL,
    attribute_name     varchar(200) NOT NULL,
    attribute_bytes    bytea        NOT NULL,
    CONSTRAINT spring_session_attributes_pk PRIMARY KEY (session_primary_id, attribute_name),
    CONSTRAINT spring_session_attributes_fk FOREIGN KEY (session_primary_id)
        REFERENCES spring_session (primary_id) ON DELETE CASCADE
);
