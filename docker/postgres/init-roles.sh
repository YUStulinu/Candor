#!/bin/sh
# Runs once, when the database volume is first created.
#
# Two roles, least privilege:
#   candor_owner  owns the schema; Flyway connects as it to run migrations.
#   candor_app    the application at runtime: reads and writes rows, nothing else.
#                   It is not a superuser, so row-level security applies to it.
#
# Names and passwords are passed as psql variables (:"name" / :'value'), which
# psql quotes correctly — no string concatenation into SQL.
set -eu

psql -v ON_ERROR_STOP=1 --username "$POSTGRES_USER" --dbname "$POSTGRES_DB" \
     -v db="$POSTGRES_DB" \
     -v owner="$CANDOR_DB_OWNER_USER" -v owner_password="$CANDOR_DB_OWNER_PASSWORD" \
     -v app="$CANDOR_DB_APP_USER" -v app_password="$CANDOR_DB_APP_PASSWORD" <<'EOSQL'
CREATE ROLE :"owner" LOGIN PASSWORD :'owner_password';
CREATE ROLE :"app" LOGIN PASSWORD :'app_password';
ALTER DATABASE :"db" OWNER TO :"owner";
ALTER SCHEMA public OWNER TO :"owner";
REVOKE CREATE ON SCHEMA public FROM PUBLIC;
GRANT USAGE ON SCHEMA public TO :"app";
EOSQL
