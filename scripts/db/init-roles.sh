#!/bin/sh
# Runs once on an empty data volume. Creates the owner of the schema (migrations) and the role of the service.
set -eu
psql -v ON_ERROR_STOP=1 -U "$POSTGRES_USER" -d "$POSTGRES_DB" \
  -v owner_password="$SIEVEPOINT_DB_OWNER_PASSWORD" -v app_password="$SIEVEPOINT_DB_APP_PASSWORD" \
  -v db="$POSTGRES_DB" <<'SQL'
create role sievepoint_owner login password :'owner_password';
create role sievepoint_app login password :'app_password';
revoke all on database :"db" from public;
grant connect on database :"db" to sievepoint_owner, sievepoint_app;
alter schema public owner to sievepoint_owner;
revoke create on schema public from public;
grant usage on schema public to sievepoint_app;
SQL
