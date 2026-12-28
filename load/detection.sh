#!/bin/sh
# What the first rules find in a month of invented payments. Starts and removes a stack of its own.
# The rules were chosen while looking at the seed 20261228, so this uses another one.
# Fails if the database does not have everything, because then the numbers would be wrong.
set -eu
cd "$(dirname "$0")/.."
export COMPOSE_PROJECT_NAME=sievepoint-load SIEVEPOINT_PORT="${SIEVEPOINT_PORT:-18080}"
export SEED="${SEED:-7}" LIVE=false CUSTOMERS="${CUSTOMERS:-5000}"
compose() { docker compose --progress quiet -f docker-compose.yml -f load/compose.yml "$@"; }
sql() { compose exec -T postgres psql -U postgres -d sievepoint -qAtc "$1"; }
kafka() { program=$1; shift; compose exec -T -e KAFKA_HEAP_OPTS=-Xmx128m kafka "/opt/kafka/bin/$program" --bootstrap-server localhost:9092 "$@"; }
fail() { echo "FAIL $1" >&2; exit 1; }
wait_for() { # what, command
  what=$1
  shift
  for _ in $(seq 120); do "$@" && return; sleep 1; done
  fail "$what: not complete after 120 tries"
}
# Whether a group has read all partitions of a topic up to the end.
has_read() { # group, topic
  kafka kafka-consumer-groups.sh --describe --group "$1" 2>/dev/null |
    awk -v topic="$2" '$2 == topic { all++; if ($6 == "0") read++ } END { exit !(all > 0 && read == all) }'
}
trap 'compose down -v >/dev/null 2>&1' EXIT
compose up -d --build --wait server engine
compose run --build --rm --no-deps -T generator
answer=$(compose run --rm --no-deps -T generator audit) || { echo "$answer"; fail "payments and decisions differ"; }
echo "$answer"

decided=$(echo "$answer" | sed -n 's/^payments \([0-9]*\).*/\1/p')
all_decisions() { [ "$(sql 'select count(*) from decision')" = "$decided" ]; }
wait_for "decisions in the database" all_decisions
wait_for "labels in the database" has_read sievepoint-server labels

# Alerts come after the decisions. All of them are in Kafka when the engine has read every device.
wait_for "devices" has_read sievepoint-engine device-sightings
# The end of this topic is the end of a transaction and not an alert, so the server never seems to have read all of it.
last=$(kafka kafka-console-consumer.sh --topic alerts --from-beginning --isolation-level read_committed --timeout-ms 10000 \
  --formatter-property print.offset=true --formatter-property print.value=false 2>/dev/null | tr -d '\0' |
  sed -n 's/^.*Offset:\([0-9]*\).*/\1/p' | tail -1)
[ -n "$last" ] || fail "there are no alerts"
all_alerts() {
  kafka kafka-consumer-groups.sh --describe --group sievepoint-server 2>/dev/null |
    awk -v last="$last" '$2 == "alerts" && $4 > last + 0 { read = 1 } END { exit !read }'
}
wait_for "alerts in the database" all_alerts
echo "ok   the database has all decisions, labels and alerts"
compose exec -T postgres psql -v ON_ERROR_STOP=1 -U postgres -d sievepoint -q <load/detection.sql
