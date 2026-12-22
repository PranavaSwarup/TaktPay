#!/usr/bin/env bash
# Runs scripts/explain.sql in a temporary database with the same tables as wallet-service.
set -euo pipefail
cd "$(dirname "$0")/.."
postgres() { docker compose exec -T postgres "$@"; }

postgres dropdb -U taktpay --if-exists wallet_explain </dev/null
trap 'postgres dropdb -U taktpay --force wallet_explain </dev/null' EXIT
postgres createdb -U taktpay wallet_explain </dev/null
postgres pg_dump -U taktpay --schema-only wallet </dev/null | postgres psql -qU taktpay -d wallet_explain >/dev/null
postgres psql -qXU taktpay -d wallet_explain -v ON_ERROR_STOP=1 < scripts/explain.sql
