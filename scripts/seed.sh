#!/bin/sh
# Fills the demo through the public API. Harmless to run again, also after a run that was interrupted.
#   seed.sh rules   adds versions of some rules, before the first payment is decided
#   seed.sh marks   marks some cases, after the past of the generator was decided
set -eu
if [ -z "$KEY" ]; then
  echo "The key is random, so there is no sample data."
  exit 0
fi
get() { curl -sS --fail-with-body "$API/v1$1" -H "Authorization: Bearer $KEY"; }
post() { # path, body
  curl -sS --fail-with-body "$API/v1$1" -H "Authorization: Bearer $KEY" -H 'Content-Type: application/json' \
    --data "$2" > /dev/null
}
change() { post "$1" "{\"revision\":$(get /ruleset | sed 's/.*"revision":\([0-9]*\).*/\1/')}"; }
has_two() { case "$(get "/rules/$1")" in *'"version":2,'*) return 0 ;; *) return 1 ;; esac; }
status_of_two() { get "/rules/$1" | sed 's/.*"version":2,\(.*\)/\1/; s/"version":1,.*//; s/.*"status":"\([A-Z_]*\)".*/\1/'; }

rules() {
  # Was live for a moment and was rolled back.
  has_two velocity || post /rules/velocity/versions '{"points":30,"note":"Three in ten minutes instead of five",
    "parameters":{"measure":"COUNT","atLeast":"3","windowSeconds":"600"}}'
  case "$(status_of_two velocity)" in
    DRAFT) change /rules/velocity/versions/2/activate && change /rules/velocity/roll-back ;;
    LIVE) change /rules/velocity/roll-back ;;
  esac
  # In shadow from the first payment on, so there is something to compare. One of them is better than what is live.
  has_two spending || post /rules/spending/versions '{"points":25,"note":"Many high payments in a row stay under five times the usual amount",
    "parameters":{"atLeastPercent":"300","minPayments":"5"}}'
  has_two impossible-travel || post /rules/impossible-travel/versions '{"points":35,"note":"Terminals near a border often have a wrong place",
    "parameters":{"overKmh":"900","fromKm":"800"}}'
  for rule in spending impossible-travel; do
    if [ "$(status_of_two "$rule")" != DRAFT ]; then
      echo "Version 2 of $rule is already there."
    else
      change "/rules/$rule/versions/2/shadow"
      echo "Version 2 of $rule is in shadow."
    fi
  done
}

open() { get '/cases?state=OPEN' | sed 's/^{"open":\([0-9]*\).*/\1/'; }

marks() {
  # The past is sent at once. It has been decided when the number of cases stays the same for a while.
  before=-1
  for _ in $(seq 90); do
    now=$(open)
    [ "$now" -gt 10 ] && [ "$now" -le $((before + 2)) ] && break
    before=$now
    sleep 5
  done
  case "$(get '/cases?state=MARKED')" in *'"transactionId"'*)
    echo "Some cases already have a mark."
    return
    ;;
  esac
  # Not the newest ones, because somebody who opens the console should find work.
  get '/cases?state=OPEN' | sed 's/{"transactionId"/\n&/g' | sed -n '12,19p' |
    sed 's/^{"transactionId":"\([^"]*\)".*"outcome":"\([A-Z]*\)".*/\1 \2/' |
    while read -r id outcome; do
      verdict=FRAUD
      [ "$outcome" = APPROVE ] && verdict=LEGITIMATE
      post "/cases/$id/mark" "{\"verdict\":\"$verdict\",\"version\":0}"
    done
  echo "Marked 8 cases."
}

"$1"
