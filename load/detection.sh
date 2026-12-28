#!/bin/sh
# What the first rules find in a month of invented payments. Starts and removes a stack of its own.
# The rules were chosen while looking at the seed 20261228, so this uses another one.
set -eu
cd "$(dirname "$0")/.."
export COMPOSE_PROJECT_NAME=sievepoint-load SIEVEPOINT_PORT="${SIEVEPOINT_PORT:-18080}"
export SEED="${SEED:-7}" LIVE=false CUSTOMERS="${CUSTOMERS:-5000}"
compose() { docker compose --progress quiet -f docker-compose.yml -f load/compose.yml "$@"; }
sql() { compose exec -T postgres psql -U postgres -d sievepoint -qAtc "$1"; }
trap 'compose down -v >/dev/null 2>&1' EXIT
compose up -d --build --wait server engine
compose run --build --rm --no-deps -T generator
answer=$(compose run --rm --no-deps -T generator audit)
echo "$answer"
decided=$(echo "$answer" | sed -n 's/^payments \([0-9]*\).*/\1/p')
for _ in $(seq 120); do [ "$(sql 'select count(*) from decision')" = "$decided" ] && break; sleep 1; done
# Alerts come after the decisions. They are complete when the engine has read the devices as well.
last=-1
while now=$(sql 'select count(*) from alert') && [ "$now" != "$last" ]; do last=$now; sleep 3; done
compose exec -T postgres psql -U postgres -d sievepoint -q <load/detection.sql
