-- The application's own role for the integration tests: a normal login role,
-- not a superuser, so PostgreSQL enforces row-level security for it.
-- (Testcontainers runs this as the container's superuser before the tests.)
CREATE ROLE candor_app LOGIN PASSWORD 'candor_app';
GRANT USAGE ON SCHEMA public TO candor_app;
