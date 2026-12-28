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

answer=$(docker compose run --rm --no-deps -T generator audit)
echo "$answer"
case "$answer" in *"dead letters {MALFORMED="*) echo "ok   broken records are among the dead letters" ;;
  *) fail "no broken record was put aside" ;; esac

payments=$(echo "$answer" | sed -n 's/^payments \([0-9]*\).*/\1/p')
until_true "the database has all $payments decisions" 120 "select count(*) >= $payments from decision"

[ "$(curl -s -o /dev/null -w '%{http_code}' "$URL/rules")" = 401 ] || fail "the API is open to everybody"
echo "ok   the API wants a key"

# Device farms are found after the decision, and each payment of one is a case.
until_true "shared devices became cases" 60 "select count(*) > 10 from alert join fraud_case using (transaction_id)"

# New limits are used by the running engine, and it does not have to be started again.
before=$(revision)
api PUT /ruleset/limits -d "{\"revision\":$before,\"review\":41,\"decline\":71}" > /dev/null
until_true "payments are decided with the new rules" 60 "select exists (select from decision where revision > $before)"
api PUT /ruleset/limits -d "{\"revision\":$(revision),\"review\":40,\"decline\":70}" > /dev/null
until_true "no payment was decided with rules that do not exist" 1 \
  "select not exists (select from decision d where not exists (select from revision r where r.revision = d.revision))"

# A candidate is asked next to the live version and can be compared with it.
api POST /rules/new-device/versions -d '{"points":60,"parameters":{"newForSeconds":"0"},"note":"smoke test"}' > /dev/null
version=$(psql "select max(version) from rule_version where rule_id = 'new-device'")
api POST "/rules/new-device/versions/$version/shadow" -d "{\"revision\":$(revision)}" > /dev/null
until_true "the candidate answers" 60 "select exists (select from decision, jsonb_array_elements(shadows) s
  where s->'result'->>'ruleId' = 'new-device' and s->'result'->>'version' = '$version')"
api GET "/rules/new-device/versions/$version/comparison" | grep -q "\"candidate\":$version" || fail "no comparison"
api POST /rules/new-device/end-shadow -d "{\"revision\":$(revision)}" > /dev/null

# Everything that was decided so far is decided again, with the rules that each payment had.
replay=$(api POST /replays -d '{"ruleId":"impossible-travel","version":1}' | sed 's/^{"id":\([0-9]*\).*/\1/')
until_true "the replay ended" 240 "select state in ('DONE', 'FAILED') from replay where id = $replay"
psql "select 'replay: ' || payments || ' payments, ' || coalesce(report->>'identical', '0') || ' identical, '
      || round(extract(epoch from finished_at - started_at), 1) || ' s ' || coalesce(error, '') from replay where id = $replay"
until_true "every decision came out the same" 1 "select (report->>'identical')::bigint = payments
  and payments >= $payments and report->>'digest' = report->>'replayDigest' from replay where id = $replay"
