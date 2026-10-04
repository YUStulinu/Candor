-- Row-level security: per-user isolation enforced by PostgreSQL itself.
--
-- The application already scopes every query by user_id. RLS is the second,
-- independent layer: even a query that forgets its WHERE clause only ever sees
-- the current user's rows. At the start of every transaction the app runs
--     set_config('app.user_id', '<uuid>', true)   -- true = transaction-local
-- (see TenantAwareJpaTransactionManager). Touching a user-data table with no
-- scope at all — a query that ran outside a transaction, say — raises an error
-- instead of quietly matching nothing, so such a bug can't go unnoticed.
--
-- Background workers that must look across users (claiming queued AI tasks,
-- cleanup jobs) set app.system = 'on' for that one transaction only.
--
-- Note: PostgreSQL superusers and roles with BYPASSRLS skip these policies.
-- Run the application as an ordinary role (the docker-compose setup does);
-- the app logs a warning at startup if it is not.

CREATE FUNCTION app_is_system() RETURNS boolean
    LANGUAGE sql STABLE PARALLEL SAFE
AS $$ SELECT coalesce(current_setting('app.system', true), '') = 'on' $$;

CREATE FUNCTION app_current_user_id() RETURNS uuid
    LANGUAGE plpgsql STABLE PARALLEL SAFE
AS $$
DECLARE
    configured text := nullif(current_setting('app.user_id', true), '');
BEGIN
    IF configured IS NULL AND NOT app_is_system() THEN
        RAISE EXCEPTION 'No tenant scope: user data was accessed outside a scoped transaction'
            USING ERRCODE = 'insufficient_privilege',
                  HINT = 'Run the query inside @Transactional, with TenantContext set for background work.';
    END IF;
    RETURN configured::uuid;
END
$$;

DO $$
DECLARE
    t text;
BEGIN
    FOREACH t IN ARRAY ARRAY['cvs', 'job_applications', 'job_status_history',
                             'job_analyses', 'cover_letters', 'ai_tasks']
    LOOP
        EXECUTE format('ALTER TABLE %I ENABLE ROW LEVEL SECURITY', t);
        -- FORCE: the policies apply to the table owner too, so a single-role
        -- setup (owner = application user) is still isolated.
        EXECUTE format('ALTER TABLE %I FORCE ROW LEVEL SECURITY', t);
        EXECUTE format(
            'CREATE POLICY user_isolation ON %I
                 USING (user_id = app_current_user_id() OR app_is_system())
                 WITH CHECK (user_id = app_current_user_id() OR app_is_system())', t);
    END LOOP;
END
$$;

-- Least privilege for the application role: data access only, no DDL, and no
-- access to Flyway's own history table.
GRANT SELECT, INSERT, UPDATE, DELETE ON
    users, spring_session, spring_session_attributes,
    cvs, job_applications, job_status_history, job_analyses, cover_letters,
    ai_tasks, rate_limit_buckets
TO ${app_role};

GRANT USAGE, SELECT ON ALL SEQUENCES IN SCHEMA public TO ${app_role};
GRANT EXECUTE ON FUNCTION app_current_user_id(), app_is_system() TO ${app_role};
