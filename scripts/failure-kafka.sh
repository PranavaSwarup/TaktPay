#!/usr/bin/env bash
# The question this demo answers: if Kafka is down, can people still pay, and does every event arrive later,
# exactly once?
set -euo pipefail
cd "$(dirname "$0")/.."
source scripts/common.sh

PAYMENTS=100
AMOUNT=1000    # paise
TOP_UP=1000000 # paise
RUN=$(date +%s)

waiting_events() { metric wallet-service 8082 '^taktpay_outbox_pending'; }

echo "1. Creating Alice and Bob, and topping up Alice with $(rupees $TOP_UP)"
BOB_HANDLE=bob_$RUN
ALICE=$(register "alice_$RUN" Alice)
BOB=$(register "$BOB_HANDLE" Bob)
BOB_ID=$(call GET /api/users/me "$BOB" | jq -r .id)
call POST /api/topups "$ALICE" "{\"amountPaise\":$TOP_UP}" "topup-$RUN" >/dev/null
alice_has_money() { [ "$(balance "$ALICE")" = $TOP_UP ]; }
bob_has_wallet() { [ "$(balance "$BOB")" = 0 ]; }
wait_for "the top-up" alice_has_money
wait_for "Bob's wallet" bob_has_wallet

echo "2. Killing Kafka"
docker compose kill -s SIGKILL kafka >/dev/null 2>&1
killed=$(date +%s)

echo "3. Alice sends Bob $PAYMENTS payments of $(rupees $AMOUNT) while Kafka is down"
refused=0
for i in $(seq $PAYMENTS); do
  call POST /api/transfers "$ALICE" "{\"toHandle\":\"$BOB_HANDLE\",\"amountPaise\":$AMOUNT}" "pay-$RUN-$i" \
    >/dev/null || refused=$((refused + 1))
  sleep 0.05 # stay below the gateway's rate limit
done
bob=$(balance "$BOB")
echo "   Refused: $refused. Bob already has $(rupees "$bob")."
while [ $(($(date +%s) - killed)) -lt 15 ]; do sleep 1; done
echo "   Events waiting in the outbox: $(waiting_events)"

echo "4. Starting Kafka again after $(($(date +%s) - killed)) seconds"
docker compose up -d --no-build --no-deps --wait kafka >/dev/null 2>&1
started=$(date +%s)
outbox_empty() { [ "$(waiting_events)" = 0 ]; }
wait_for "the outbox to empty" outbox_empty
echo "   The outbox was empty $(($(date +%s) - started)) seconds after Kafka was healthy"

# Counted in the database, because the API shows 100 notifications at most.
notifications() {
  docker compose exec -T postgres psql -U taktpay -d notifications -tAc \
    "select count(*) from notifications where user_id = '$BOB_ID' and title = 'Money received'" </dev/null
}
all_notified() { [ "$(notifications)" -ge $PAYMENTS ]; }
wait_for "Bob's notifications" all_notified
echo "   Bob's last notification came $(($(date +%s) - started)) seconds after Kafka was healthy"
sleep 5 # if anything was sent twice, give the second copy time to show up

echo "5. Counting"
count=$(notifications)
audit=$(call GET /api/wallet/reconciliation "$ALICE" | jq -r .ok)
echo "   Bob: $(rupees "$bob"), expected $(rupees $((PAYMENTS * AMOUNT))). Notifications: $count, expected $PAYMENTS"
echo "   The books balance: $audit"

if [ $refused -eq 0 ] && [ "$bob" = $((PAYMENTS * AMOUNT)) ] && [ "$count" = $PAYMENTS ] && [ "$audit" = true ]; then
  echo "PASS: every payment worked without Kafka, and every event arrived exactly once afterwards."
else
  echo "FAIL: the numbers don't match."; exit 1
fi
