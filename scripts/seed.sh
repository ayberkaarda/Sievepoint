#!/bin/sh
# Fills the demo through the public API. Harmless to run again, also after a run that was interrupted: it looks at what
# is there and does the rest. Two at the same time could both add a version, but the compose file runs only one.
#   seed.sh rules   adds versions of some rules, before the first payment is decided
#   seed.sh marks   marks some cases, after the past of the generator was decided
set -eu
WANTED=8
if [ -z "$KEY" ]; then
  echo "The key is random, so there is no sample data."
  exit 0
fi
fail() { echo "FAIL $1" >&2; exit 1; }

# The answer is in $answer. A shell does not stop for an error inside of $(...) that is a part of something else, so
# every request is a line of its own here and ends the script if it fails.
request() { # path, and more for curl
  path=$1
  shift
  answer=$(curl -sS --fail-with-body --connect-timeout 5 --max-time 30 "$API/v1$path" \
    -H "Authorization: Bearer $KEY" "$@") || fail "$path: $answer"
}
post() { request "$1" -H 'Content-Type: application/json' --data "$2"; } # path, body
change() { # path
  request /ruleset
  revision=$(echo "$answer" | sed -n 's/.*"revision":\([0-9]*\).*/\1/p')
  [ -n "$revision" ] || fail "the set of rules has no revision"
  post "$1" "{\"revision\":$revision}"
}

# Sets $status to the one of version 2, or to NONE.
look() { # rule
  request "/rules/$1"
  case "$answer" in
    *'"version":2,'*)
      status=$(echo "$answer" | sed 's/.*"version":2,\(.*\)/\1/; s/"version":1,.*//' |
        sed -n 's/.*"status":"\([A-Z_]*\)".*/\1/p')
      [ -n "$status" ] || fail "version 2 of $1 has no status"
      ;;
    *'"version":1,'*) status=NONE ;;
    *) fail "$1 has no versions" ;;
  esac
}

rules() {
  # Was live for a moment and was rolled back.
  look velocity
  [ "$status" != NONE ] || post /rules/velocity/versions '{"points":30,"note":"Three in ten minutes instead of five",
    "parameters":{"measure":"COUNT","atLeast":"3","windowSeconds":"600"}}'
  case "$status" in
    NONE | DRAFT)
      change /rules/velocity/versions/2/activate
      change /rules/velocity/roll-back
      echo "Version 2 of velocity was live and was rolled back."
      ;;
    LIVE)
      change /rules/velocity/roll-back
      echo "Version 2 of velocity was rolled back."
      ;;
    *) echo "Version 2 of velocity is already there." ;;
  esac
  # In shadow from the first payment on, so there is something to compare. One of them is better than what is live.
  shadow spending '{"points":25,"note":"Many high payments in a row stay under five times the usual amount",
    "parameters":{"atLeastPercent":"300","minPayments":"5"}}'
  shadow impossible-travel '{"points":35,"note":"Terminals near a border often have a wrong place",
    "parameters":{"overKmh":"900","fromKm":"800"}}'
}

shadow() { # rule, its version 2
  look "$1"
  [ "$status" != NONE ] || post "/rules/$1/versions" "$2"
  case "$status" in
    NONE | DRAFT)
      change "/rules/$1/versions/2/shadow"
      echo "Version 2 of $1 is in shadow."
      ;;
    *) echo "Version 2 of $1 is already there." ;;
  esac
}

# The cases of an answer, one in each line.
lines() { echo "$answer" | sed 's/{"transactionId"/\n&/g' | grep '^{"transactionId"' || true; }

marks() {
  # Marks of a person count as well. Whoever took one back gets another one, because a case that somebody touched is
  # never touched here.
  request '/cases?state=MARKED'
  marked=$(lines | wc -l)
  if [ "$marked" -ge "$WANTED" ]; then
    echo "At least $WANTED cases already have a mark."
    return
  fi
  # The past is sent at once. It has been decided when the number of cases stays the same for a while.
  before=-1
  for _ in $(seq 90); do
    request '/cases?state=OPEN'
    now=$(echo "$answer" | sed -n 's/^{"open":\([0-9]*\).*/\1/p')
    [ -n "$now" ] || fail "the list of cases has no number"
    [ "$now" -gt 10 ] && [ "$now" -le $((before + 2)) ] && break
    before=$now
    sleep 5
  done
  # Not the newest ones, because somebody who opens the console should find work.
  cases=$(lines | tail -n +12 | grep '"version":0}' | head -n $((WANTED - marked)) |
    sed 's/^{"transactionId":"\([^"]*\)".*"outcome":"\([A-Z]*\)".*/\1 \2/')
  done=0
  while read -r id outcome; do
    [ -n "$id" ] || continue
    verdict=FRAUD
    [ "$outcome" = APPROVE ] && verdict=LEGITIMATE
    post "/cases/$id/mark" "{\"verdict\":\"$verdict\",\"version\":0}"
    done=$((done + 1))
  done <<END
$cases
END
  echo "Marked $done cases, $marked had a mark before."
  [ $((marked + done)) -ge "$WANTED" ] || fail "there should be $WANTED"
}

"$1"
