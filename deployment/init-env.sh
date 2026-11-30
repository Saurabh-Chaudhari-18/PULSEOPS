#!/bin/sh
# Creates deployment/.env from .env.example with four new random secrets (never printed).
# Usage: ./init-env.sh [--no-email]
set -eu
cd "$(dirname "$0")"
[ -e .env ] && { echo ".env already exists - delete it first if you really want new secrets." >&2; exit 1; }
umask 077
secret() { openssl rand -base64 48 | tr -d '\n'; }
while IFS= read -r line || [ -n "$line" ]; do
  case "$line" in
    POSTGRES_SUPERUSER_PASSWORD=|PULSEOPS_DB_PASSWORD=|PULSEOPS_JWT_SECRET=|PULSEOPS_ML_SECRET=)
      printf '%s%s\n' "$line" "$(secret)" ;;
    PULSEOPS_REQUIRE_EMAIL_VERIFICATION=*)
      if [ "${1:-}" = "--no-email" ]; then echo "PULSEOPS_REQUIRE_EMAIL_VERIFICATION=false"; else echo "$line"; fi ;;
    *) printf '%s\n' "$line" ;;
  esac
done < .env.example > .env
echo "Created $(pwd)/.env with new random secrets."
