#!/bin/sh
# Checks a running stack from the outside. Run it against a demo: it changes the rules and changes them back.
set -eu
URL="http://localhost:${SIEVEPOINT_PORT:-8080}/v1"
KEY="${SIEVEPOINT_ADMIN_KEY:-demo-admin-key-change-me-0123456789}"

api() { method="$1"; path="$2"; shift 2; curl -fsS -X "$method" -H "Authorization: Bearer $KEY" -H 'Content-Type: application/json' "$URL$path" "$@"; }
psql() { docker compose exec -T postgres psql -U postgres -d sievepoint -Atc "$1"; }
fail() { echo "FAIL $1" >&2; exit 1; }
revision() { api GET /ruleset | sed 's/.*"revision":\([0-9]*\).*/\1/'; }
until_true() { # what, seconds, SQL that gives t
  for _ in $(seq "$2"); do [ "$(psql "$3")" = t ] && { echo "ok   $1"; return; }; sleep 1; done
  fail "$1"
}

answer=$(docker compose run --rm -T generator audit)
echo "$answer"
case "$answer" in *"dead letters {MALFORMED="*) echo "ok   broken records are among the dead letters" ;;
  *) fail "no broken record was put aside" ;; esac

payments=$(echo "$answer" | sed -n 's/^payments \([0-9]*\).*/\1/p')
until_true "the database has all $payments decisions" 120 "select count(*) >= $payments from decision"

[ "$(curl -s -o /dev/null -w '%{http_code}' "$URL/rules")" = 401 ] || fail "the API is open to everybody"
echo "ok   the API wants a key"

# New limits are used by the running engine, and it does not have to be started again.
before=$(revision)
api PUT /ruleset/limits -d "{\"revision\":$before,\"review\":41,\"decline\":71}" > /dev/null
until_true "payments are decided with the new rules" 60 "select exists (select from decision where revision > $before)"
api PUT /ruleset/limits -d "{\"revision\":$(revision),\"review\":40,\"decline\":70}" > /dev/null
until_true "no payment was decided with rules that do not exist" 1 \
  "select not exists (select from decision d where not exists (select from revision r where r.revision = d.revision))"
