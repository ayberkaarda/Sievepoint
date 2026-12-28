#!/bin/sh
# Sends payments at a fixed rate to two engines while an engine, Kafka and PostgreSQL are killed in turn. Then compares
# what was sent with what was decided and with what the database has. Starts and removes a stack of its own.
# Writes load/failures.csv.
set -eu
cd "$(dirname "$0")/.."
export COMPOSE_PROJECT_NAME=sievepoint-load SIEVEPOINT_PORT="${SIEVEPOINT_PORT:-18080}"
export STANDBYS="${STANDBYS:-1}" THREADS="${THREADS:-2}"
compose() { docker compose --progress quiet -f docker-compose.yml -f load/compose.yml "$@"; }
sql() { compose exec -T postgres psql -U postgres -d sievepoint -qAtc "$1"; }
SUMMARY=$(mktemp)
trap 'rm -f "$SUMMARY"; compose down -v >/dev/null 2>&1' EXIT
compose up -d --build --wait --scale engine=2 server engine
compose build generator
compose run --rm --no-deps -T -e RATES="${RATE:-500}" -e DURATION="${DURATION:-PT70S}" -e CUSTOMERS=20000 -e HISTORY=PT48H \
  generator load >load/failures.csv 2>"$SUMMARY" &
load=$!
# The first line of the table is written when the past is done and the warm-up is over.
for _ in $(seq 240); do [ -s load/failures.csv ] && break; sleep 0.5; done
[ -s load/failures.csv ] || { echo "FAIL the measurement did not begin" >&2; cat "$SUMMARY" >&2; exit 1; }
began=$(date +%s)
hit() { # second, service, seconds until it comes back
  while [ $(($(date +%s) - began)) -lt "$1" ]; do sleep 0.2; done
  # A kill is not a request to stop: the process is gone in the middle of whatever it does.
  # One of the two engines, and all there is of the others.
  victim=$(compose ps -q "$2" | head -1)
  docker kill "$victim" >/dev/null
  echo "second $(($(date +%s) - began)): $2 was killed"
  sleep "$3"
  docker start "$victim" >/dev/null
  echo "second $(($(date +%s) - began)): $2 was started again"
}
hit 10 engine 15
hit 40 kafka 1
hit 55 postgres 2
wait "$load" || { cat "$SUMMARY" >&2; echo "FAIL not every payment got an answer" >&2; exit 1; }
grep "^[0-9]* p" "$SUMMARY"
answer=$(compose run --rm --no-deps -T generator audit) || { echo "$answer"; echo "FAIL payments and decisions differ" >&2; exit 1; }
echo "$answer"
decided=$(echo "$answer" | sed -n 's/^payments \([0-9]*\).*/\1/p')
for _ in $(seq 60); do
  stored=$(sql "select count(*) from decision" 2>/dev/null || echo 0)
  [ "$stored" = "$decided" ] && { echo "ok   every payment has one decision, and the database has all $stored"; exit 0; }
  sleep 1
done
echo "FAIL the database has $stored of $decided decisions" >&2
exit 1
