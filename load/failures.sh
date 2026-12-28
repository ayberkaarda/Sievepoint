#!/bin/sh
# Sends payments at a fixed rate to two engines while an engine, Kafka and PostgreSQL are killed in turn. While the
# engine or PostgreSQL is still down, payments have to be decided in every partition. Afterwards this compares what was
# sent with what was decided and with what the database has. Starts and removes a stack of its own.
# Writes load/failures.csv.
set -eu
cd "$(dirname "$0")/.."
export COMPOSE_PROJECT_NAME=sievepoint-load SIEVEPOINT_PORT="${SIEVEPOINT_PORT:-18080}"
export STANDBYS="${STANDBYS:-1}" THREADS="${THREADS:-2}"
PARTITIONS=12
compose() { docker compose --progress quiet -f docker-compose.yml -f load/compose.yml "$@"; }
sql() { compose exec -T postgres psql -U postgres -d sievepoint -qAtc "$1"; }
fail() { echo "FAIL $1" >&2; exit 1; }
SUMMARY=$(mktemp)
SENDER=sievepoint-load-sender
# The sender has to go as well if something failed before it was done. It would go on with the next stack.
trap 'rm -f "$SUMMARY"; docker rm -f "$SENDER" >/dev/null 2>&1; compose down -v >/dev/null 2>&1' EXIT
compose up -d --build --wait --scale engine=2 server engine
compose build generator
compose run --rm --no-deps -T --name "$SENDER" -e RATES="${RATE:-500}" -e DURATION="${DURATION:-PT150S}" \
  -e CUSTOMERS=20000 -e HISTORY=PT48H generator load >load/failures.csv 2>"$SUMMARY" &
load=$!
# The first line of the table is written when the past is done and the warm-up is over.
for _ in $(seq 240); do [ -s load/failures.csv ] && break; sleep 0.5; done
[ -s load/failures.csv ] || { cat "$SUMMARY" >&2; fail "the measurement did not begin"; }
began=$(date +%s)
second() { echo $(($(date +%s) - began)); }

# For each partition of the payments: its number, up to where the engines have decided, and its end. An engine commits
# this place together with its decisions.
places() {
  compose exec -T -e KAFKA_HEAP_OPTS=-Xmx128m kafka /opt/kafka/bin/kafka-consumer-groups.sh \
    --bootstrap-server localhost:9092 --describe --group sievepoint-engine 2>/dev/null |
    awk '$2 == "transactions" { print $3, $4, $5 }'
}
# Whether a column of the second table is at least the end in the first one and so much more, in every partition.
beyond() { # table, table, column, more
  printf '%s\nthen\n%s\n' "$1" "$2" | awk -v column="$3" -v more="$4" -v all="$PARTITIONS" '
    $1 == "then" { second = 1; next }
    !second { end[$1] = $3; next }
    ($1 in end) && $column ~ /^[0-9]+$/ && $column >= end[$1] + more { right++ }
    END { exit right != all }'
}
goes_on() { # service, its container that was killed a moment ago
  at_kill=$(places)
  # Payments that arrived after the kill, in every partition. Nobody but the ones that are left can decide them.
  arrived=no
  for _ in $(seq 20); do
    sleep 1
    wanted=$(places)
    beyond "$at_kill" "$wanted" 3 1 && { arrived=yes; break; }
  done
  [ "$arrived" = yes ] || fail "no payments arrived in some partition while $1 was down"
  decided=no
  # An engine is believed to be alive for 10 seconds, and then the other one has to begin.
  until_second=$(($(second) + 90))
  while [ "$(second)" -lt "$until_second" ]; do
    beyond "$wanted" "$(places)" 2 0 && { decided=yes; break; }
    sleep 1
  done
  [ "$decided" = yes ] || fail "some partition had no decisions while $1 was down"
  [ "$(docker inspect -f '{{.State.Running}}' "$2")" = false ] || fail "$1 came back too early"
  kill -0 "$load" 2>/dev/null || fail "the measurement ended before $1 came back, so it needs a longer DURATION"
  echo "second $(second): all $PARTITIONS partitions went on without $1"
}
hit() { # second, service, and how long it stays away: some seconds, or until the rest has gone on
  while [ "$(second)" -lt "$1" ]; do sleep 0.2; done
  # A kill is not a request to stop: the process is gone in the middle of whatever it does.
  # One of the two engines, and all there is of the others.
  victim=$(compose ps -q "$2" | head -1)
  docker kill "$victim" >/dev/null
  echo "second $(second): $2 was killed"
  if [ "$3" = "until the rest goes on" ]; then goes_on "$2" "$victim"; else sleep "$3"; fi
  docker start "$victim" >/dev/null
  echo "second $(second): $2 was started again"
}
hit 10 engine "until the rest goes on"
hit 60 kafka 1
hit 95 postgres "until the rest goes on"
wait "$load" || { cat "$SUMMARY" >&2; fail "not every payment was sent and got an answer"; }
grep "^[0-9]* p" "$SUMMARY"
answer=$(compose run --rm --no-deps -T generator audit) || { echo "$answer"; fail "payments and decisions differ"; }
echo "$answer"
decided=$(echo "$answer" | sed -n 's/^payments \([0-9]*\).*/\1/p')
for _ in $(seq 60); do
  stored=$(sql "select count(*) from decision" 2>/dev/null || echo 0)
  [ "$stored" = "$decided" ] && { echo "ok   every payment has one decision, and the database has all $stored"; exit 0; }
  sleep 1
done
fail "the database has $stored of $decided decisions"
