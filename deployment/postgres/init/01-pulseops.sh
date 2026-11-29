#!/bin/sh
# Runs once, when the PostgreSQL data volume is first created.
# Creates the application role and database. The role is deliberately NOT a superuser and
# NOT BYPASSRLS: it owns the tables (so Flyway can migrate them) and FORCE ROW LEVEL SECURITY
# still applies to it, which is what keeps tenants apart (docs/DATABASE.md).
set -eu
: "${PULSEOPS_DB_PASSWORD:?PULSEOPS_DB_PASSWORD must be set}"

psql -v ON_ERROR_STOP=1 --username "$POSTGRES_USER" --dbname postgres \
     -v app_password="$PULSEOPS_DB_PASSWORD" <<'SQL'
CREATE ROLE pulseops_app LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE NOREPLICATION NOBYPASSRLS
  PASSWORD :'app_password';
CREATE DATABASE pulseops OWNER pulseops_app;
REVOKE ALL ON DATABASE pulseops FROM PUBLIC;
SQL
