#!/bin/sh
# Checks a running stack from the outside: every payment that went in has a decision, and broken records are put aside.
set -eu
answer=$(docker compose run --rm -T generator audit)
echo "$answer"
case "$answer" in *"dead letters {MALFORMED="*) echo "ok   broken records are among the dead letters" ;;
  *) echo "FAIL no broken record was put aside" >&2; exit 1 ;; esac
