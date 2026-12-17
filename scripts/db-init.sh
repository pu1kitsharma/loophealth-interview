#!/bin/sh
set -eu
for database in loop_java loop_java_test; do
  exists=$(docker compose exec -T db psql -U app -d postgres -tAc "SELECT 1 FROM pg_database WHERE datname='$database'")
  if [ "$exists" != "1" ]; then
    docker compose exec -T db psql -U app -d postgres -c "CREATE DATABASE $database"
  fi
done
