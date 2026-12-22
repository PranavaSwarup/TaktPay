#!/usr/bin/env bash
# The question this demo answers: if wallet-service dies in the middle of moving money, is any money lost?
#
# Alice sends Bob 100 payments of 10 rupees and withdraws 500 rupees. Halfway, wallet-service is killed
# with no chance to clean up. Alice's app does what every client should: it repeats each payment that got
# no answer, with the same idempotency key.
set -euo pipefail
cd "$(dirname "$0")/.."

source scripts/common.sh

PAYMENTS=100
AMOUNT=1000        # paise
TOP_UP=1000000     # paise
WITHDRAWAL=50000   # paise
RUN=$(date +%s)
WORK=$(mktemp -d)
trap 'rm -rf "$WORK"' EXIT

# Sends payment number $1 until it gets an answer. The key never changes, so repeating is safe.
pay() {
  local tries=0
  until call POST /api/transfers "$ALICE" \
      "{\"toHandle\":\"$BOB_HANDLE\",\"amountPaise\":$AMOUNT}" "pay-$RUN-$1" >/dev/null 2>&1; do
    tries=$((tries + 1))
    [ $tries -lt 200 ] || return 1
    sleep 1
  done
  echo $tries > "$WORK/$1"
}

answered() { find "$WORK" -type f | wc -l; }

echo "1. Creating Alice and Bob, and topping up Alice with $(rupees $TOP_UP)"
BOB_HANDLE=bob_$RUN
ALICE=$(register "alice_$RUN" Alice)
BOB=$(register "$BOB_HANDLE" Bob)
call POST /api/topups "$ALICE" "{\"amountPaise\":$TOP_UP}" "topup-$RUN" >/dev/null
alice_has_money() { [ "$(balance "$ALICE")" = $TOP_UP ]; }
bob_has_wallet() { [ "$(balance "$BOB")" = 0 ]; }
wait_for "the top-up" alice_has_money
wait_for "Bob's wallet" bob_has_wallet

echo "2. Alice starts $PAYMENTS payments of $(rupees $AMOUNT), five at a time"
for worker in 0 1 2 3 4; do
  ( for i in $(seq "$worker" 5 $((PAYMENTS - 1))); do pay "$i"; sleep 0.2; done ) &
done
half_done() { [ "$(answered)" -ge $((PAYMENTS / 3)) ]; }
wait_for "the first payments" half_done

echo "3. She also withdraws $(rupees $WITHDRAWAL), and right then wallet-service is killed"
until WITHDRAWAL_ID=$(call POST /api/withdrawals "$ALICE" "{\"amountPaise\":$WITHDRAWAL}" "wd-$RUN" 2>/dev/null | jq -er .id); do
  sleep 0.5
done
docker compose kill -s SIGKILL wallet-service >/dev/null 2>&1
echo "   KILLED after $(answered) of $PAYMENTS payments. The rest are now failing and retrying."
sleep 5

echo "4. Starting wallet-service again"
docker compose up -d --no-build --no-deps --wait wallet-service >/dev/null 2>&1
wait # until every payment has its answer
[ "$(answered)" -eq $PAYMENTS ] || { echo "Some payments never got an answer"; exit 1; }
echo "   All $PAYMENTS payments answered. $(cat "$WORK"/* | awk '$1 > 0' | wc -l) of them needed a retry."

echo "5. Waiting for the withdrawal to finish"
withdrawal_status() { call GET "/api/withdrawals/$WITHDRAWAL_ID" "$ALICE" 2>/dev/null | jq -r .status; }
withdrawal_done() { [ "$(withdrawal_status)" = COMPLETED ]; }
wait_for "the withdrawal" withdrawal_done

echo "6. Counting the money"
alice=$(balance "$ALICE"); bob=$(balance "$BOB")
alice_expected=$((TOP_UP - PAYMENTS * AMOUNT - WITHDRAWAL)); bob_expected=$((PAYMENTS * AMOUNT))
report=$(call GET /api/wallet/reconciliation "$ALICE")
echo "   Alice: $(rupees "$alice"), expected $(rupees $alice_expected)"
echo "   Bob:   $(rupees "$bob"), expected $(rupees $bob_expected)"
echo "   Reconciliation: $report"

if [ "$alice" = $alice_expected ] && [ "$bob" = $bob_expected ] && [ "$(jq -r .ok <<<"$report")" = true ]; then
  echo "PASS: no money was lost and nobody paid twice."
else
  echo "FAIL: the numbers don't match."; exit 1
fi
