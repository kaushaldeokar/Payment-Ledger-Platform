#!/bin/bash
# Database-per-service: each microservice owns its own database (and Flyway history).
set -e
for db in auth_db payment_db ledger_db recon_db; do
  psql -v ON_ERROR_STOP=1 --username "$POSTGRES_USER" --dbname postgres -c "CREATE DATABASE $db"
done
