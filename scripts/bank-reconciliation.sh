#!/usr/bin/env bash
# Shows the bank reconciliation: plants one problem of each kind, ends the bank's day twice, and prints what
# TaktPay found. The last two digits of an amount choose the problem, see mock-bank's Mishap class.
set -euo pipefail
cd "$(dirname "$0")/.."
source scripts/common.sh
RUN=$(date +%s)

top_up() { call POST /api/topups "$ALICE" "{\"amountPaise\":$1}" "t-$RUN-$1" | jq -r .id; }
status_of() { call GET "/api/topups/$1" "$ALICE" | jq -r .status; }
end_the_banks_day() {
  inside mock-bank http://localhost:8090/v1/settlements '{}' >/dev/null
  inside payment-service http://localhost:8083/actuator/settlement '{}' >/dev/null
}
# found TOP_UP_ID: what the reconciliation says about it
found() {
  docker compose exec -T postgres psql -U taktpay -d payments -tAc \
    "select type || ' ' || status from settlement_differences where reference = '$1'" </dev/null
}
# expect DESCRIPTION EXPECTED ACTUAL
expect() {
  if [ "$2" = "$3" ]; then echo "  ok    $1: ${3:-nothing}"; else echo "  FAIL  $1: expected '$2' but got '$3'"; exit 1; fi
}

ALICE=$(register "alice_$RUN" Alice)
GOOD=$(top_up 50000); LOST=$(top_up 50098); REVERSED=$(top_up 50097); WRONG=$(top_up 50096); LATE=$(top_up 50095)
others_done() { for id in "$GOOD" "$REVERSED" "$WRONG" "$LATE"; do [ "$(status_of "$id")" = SUCCEEDED ] || return 1; done; }
wait_for "the top-ups" others_done
expect "a top-up whose webhook got lost is still waiting" PENDING "$(status_of "$LOST")"

echo "The bank's first day ends"
end_the_banks_day
expect "normal top-up" "" "$(found "$GOOD")"
expect "lost webhook" "MISSED_WEBHOOK FIXED_AUTOMATICALLY" "$(found "$LOST")"
expect "and its top-up" SUCCEEDED "$(status_of "$LOST")"
expect "reversed by the bank" "REVERSED_BY_BANK NEEDS_REVIEW" "$(found "$REVERSED")"
expect "one rupee missing" "WRONG_AMOUNT NEEDS_REVIEW" "$(found "$WRONG")"
expect "finished around midnight" "NOT_IN_FILE WAITING_FOR_NEXT_FILE" "$(found "$LATE")"

echo "The bank's second day ends"
end_the_banks_day
expect "finished around midnight" "NOT_IN_FILE FIXED_AUTOMATICALLY" "$(found "$LATE")"
echo "PASS"
echo "Two differences now wait for a person, and an alert is firing: http://localhost:9090/alerts"
