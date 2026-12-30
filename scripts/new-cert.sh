#!/bin/sh
# Creates a self-signed certificate for local use. Browsers will warn about it, which is expected.
set -eu
cd "$(dirname "$0")/.."
mkdir -p infra/certs
[ ! -e infra/certs/server.key ] || { echo "infra/certs/server.key already exists." >&2; exit 1; }
MSYS_NO_PATHCONV=1 openssl req -x509 -newkey ec -pkeyopt ec_paramgen_curve:prime256v1 -nodes -days 365 \
  -subj "/CN=localhost" -addext "subjectAltName=DNS:localhost,IP:127.0.0.1" \
  -keyout infra/certs/server.key -out infra/certs/server.crt 2>/dev/null
# Nginx runs as another user inside its container and must be able to read this throwaway local key.
chmod 644 infra/certs/server.key
echo "Created infra/certs/server.crt, valid for 365 days."
