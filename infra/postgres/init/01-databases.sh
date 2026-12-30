#!/bin/sh
# Runs once, when the PostgreSQL data directory is empty.
# Each service gets its own database, an owner for migrations and a restricted login for the application.
set -eu
secrets="${SECRETS_DIR:-/run/secrets}"

create_service() {
  psql -v ON_ERROR_STOP=1 --username "$POSTGRES_USER" --dbname postgres \
    -v database="$1" -v owner="$2_owner" -v app="$2_app" \
    -v owner_password="$(cat "$secrets/$2_owner_password")" \
    -v app_password="$(cat "$secrets/$2_app_password")" <<'SQL'
CREATE ROLE :"owner" LOGIN PASSWORD :'owner_password';
CREATE ROLE :"app" LOGIN PASSWORD :'app_password';
CREATE DATABASE :"database" OWNER :"owner";
REVOKE ALL ON DATABASE :"database" FROM PUBLIC;
GRANT CONNECT ON DATABASE :"database" TO :"app";
SQL
}

create_service orders order
create_service inventory inventory
create_service payments payment

# Keycloak manages its own schema, so it needs only one login.
psql -v ON_ERROR_STOP=1 --username "$POSTGRES_USER" --dbname postgres \
  -v password="$(cat "$secrets/keycloak_password")" <<'SQL'
CREATE ROLE keycloak LOGIN PASSWORD :'password';
CREATE DATABASE keycloak OWNER keycloak;
REVOKE ALL ON DATABASE keycloak FROM PUBLIC;
SQL
