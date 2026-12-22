#!/bin/sh
# Runs once, when the Postgres volume is empty. One server to save memory, but one database per service:
# no service can query another service's tables.
set -e
for db in users wallet payments fraud notifications assistant; do
  createdb --username "$POSTGRES_USER" "$db"
done
