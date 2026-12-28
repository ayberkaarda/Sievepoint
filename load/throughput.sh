#!/bin/sh
# How long a payment waits for its decision at several rates. One engine, a stack of its own that is removed afterwards.
# Writes load/throughput.csv.
set -eu
cd "$(dirname "$0")/.."
export COMPOSE_PROJECT_NAME=sievepoint-load SIEVEPOINT_PORT="${SIEVEPOINT_PORT:-18080}"
compose() { docker compose --progress quiet -f docker-compose.yml -f load/compose.yml "$@"; }
trap 'compose down -v >/dev/null 2>&1' EXIT
compose up -d --build --wait server engine
compose build generator
compose run --rm --no-deps -T -e RATES="${RATES:-1000,2500,5000,10000,15000,20000}" -e DURATION="${DURATION:-PT20S}" \
  -e CUSTOMERS="${CUSTOMERS:-50000}" -e HISTORY="${HISTORY:-PT72H}" generator load >load/throughput.csv
compose run --rm --no-deps -T generator audit
