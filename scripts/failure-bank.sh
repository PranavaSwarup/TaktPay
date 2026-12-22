#!/usr/bin/env bash
# The question this demo answers: if the connection to the bank breaks while people withdraw money, does every
# withdrawal still end the same way on both sides?
#
# Two different failures, because they need different repairs:
#   A. The bank gets our request, but its answer is lost. The payout exists, and we don't know it. Simply
#      sending a new payout could pay twice.
#   B. The connection is refused. The payout doesn't exist, and someone has to send it later.
set -euo pipefail
cd "$(dirname "$0")/.."
source scripts/common.sh

TOP_UP=1000000 # paise
RUN=$(date +%s)
TOXIPROXY=http://localhost:8474
IDS=()

with_toxiproxy() { docker compose -f docker-compose.yml -f docker-compose.failures.yml "$@"; }
back_to_normal() {
  docker compose up -d --no-build --no-deps --wait payment-service >/dev/null 2>&1
  with_toxiproxy rm -sf toxiproxy >/dev/null 2>&1
}
trap back_to_normal EXIT

toxiproxy() { curl -sS --fail -X "$1" "$TOXIPROXY$2" ${3:+-d "$3"} >/dev/null; }

# start_withdrawals FIRST LAST. Every fourth amount ends in 99 paise, which the bank declines.
start_withdrawals() {
  for i in $(seq "$1" "$2"); do
    local amount=10000
    [ $((i % 4)) -eq 0 ] && amount=10099
    IDS+=("$(call POST /api/withdrawals "$ALICE" "{\"amountPaise\":$amount}" "wd-$RUN-$i" | jq -er .id)")
  done
}
status_of() { call GET "/api/withdrawals/$1" "$ALICE" | jq -r .status; }
finished_count() {
  local count=0
  for id in "${IDS[@]}"; do
    case $(status_of "$id") in COMPLETED|FAILED) count=$((count + 1)) ;; esac
    sleep 0.05 # stay below the gateway's rate limit
  done
  echo $count
}
breaker_is() { [ "$(metric payment-service 8083 "^resilience4j_circuitbreaker_state.*state=\"$1\"")" = 1 ]; }

echo "1. Putting Toxiproxy between payment-service and the bank, and giving Alice $(rupees $TOP_UP)"
with_toxiproxy up -d --no-build --no-deps --wait toxiproxy payment-service >/dev/null 2>&1
ALICE=$(register "alice_$RUN" Alice)
# payment-service has a new address, and the gateway needs a moment to notice. Same key, so repeating is safe.
top_up() { call POST /api/topups "$ALICE" "{\"amountPaise\":$TOP_UP}" "topup-$RUN" >/dev/null 2>&1; }
wait_for "the gateway to find payment-service" top_up
alice_has_money() { [ "$(balance "$ALICE")" = $TOP_UP ]; }
wait_for "the top-up" alice_has_money

echo "2. Failure A: the bank's answers get lost. Alice starts 10 withdrawals"
toxiproxy POST /proxies/bank/toxics '{"name":"lost","type":"timeout","stream":"downstream","attributes":{"timeout":500}}'
start_withdrawals 1 10
wait_for "the circuit breaker to open" breaker_is open
echo "   The circuit breaker is OPEN: payment-service has stopped calling the bank"

echo "3. Failure B: the connection is refused. Alice starts 10 more"
toxiproxy POST /proxies/bank '{"enabled":false}'
start_withdrawals 11 20
sleep 15
echo "   After 15 seconds, $(finished_count) of ${#IDS[@]} are finished. The bank's webhooks still reach us."

echo "4. Repairing the connection"
toxiproxy DELETE /proxies/bank/toxics/lost
toxiproxy POST /proxies/bank '{"enabled":true}'
repaired=$(date +%s)
all_finished() { [ "$(finished_count)" -eq ${#IDS[@]} ]; }
wait_for "all withdrawals to finish" all_finished
echo "   All ${#IDS[@]} finished $(($(date +%s) - repaired)) seconds after the repair"
wait_for "the circuit breaker to close" breaker_is closed
echo "   The circuit breaker is CLOSED again $(($(date +%s) - repaired)) seconds after the repair"

echo "5. Comparing with the bank"
wrong=0; paid=0; refunded=0
for id in "${IDS[@]}"; do
  ours=$(status_of "$id")
  banks=$(inside mock-bank "http://localhost:8090/v1/operations/$id" | jq -r .status)
  case "$ours/$banks" in
    COMPLETED/SUCCEEDED) paid=$((paid + 1)) ;;
    FAILED/FAILED) refunded=$((refunded + 1)) ;;
    *) echo "   $id: we say $ours, the bank says $banks"; wrong=$((wrong + 1)) ;;
  esac
done
alice=$(balance "$ALICE"); expected=$((TOP_UP - paid * 10000))
audit=$(call GET /api/wallet/reconciliation "$ALICE" | jq -r .ok)
echo "   Paid out: $paid. Declined and refunded: $refunded. Different on both sides: $wrong"
echo "   Alice: $(rupees "$alice"), expected $(rupees $expected). The books balance: $audit"

if [ $wrong -eq 0 ] && [ "$alice" = $expected ] && [ "$audit" = true ]; then
  echo "PASS: every withdrawal ended the same way on both sides, and nobody was paid twice."
else
  echo "FAIL: the numbers don't match."; exit 1
fi
