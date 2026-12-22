#!/usr/bin/env bash
# Walks through every feature of a running TaktPay as a real client would. Start it first with "make up".
set -euo pipefail

API=${API:-http://localhost:8080}
RUN=$(date +%s)
command -v jq >/dev/null || { echo "Please install jq first: sudo apt install jq"; exit 1; }

# request METHOD PATH TOKEN [BODY] [IDEMPOTENCY_KEY]. Prints the body, then the HTTP status on its own line.
request() {
  local args=(-sS --max-time 20 -w '\n%{http_code}' -X "$1" "$API$2" -H "Content-Type: application/json")
  [ -n "$3" ] && args+=(-H "Authorization: Bearer $3")
  [ -n "${4:-}" ] && args+=(-d "$4")
  [ -n "${5:-}" ] && args+=(-H "Idempotency-Key: $5")
  curl "${args[@]}"
}
body() { request "$@" | sed '$d'; }
status() { request "$@" | tail -n 1; }

# expect DESCRIPTION EXPECTED ACTUAL
expect() {
  if [ "$2" = "$3" ]; then echo "  ok    $1"; else echo "  FAIL  $1: expected '$2' but got '$3'"; exit 1; fi
}

# eventually DESCRIPTION EXPECTED COMMAND...: some results arrive through Kafka, so give them up to 30 seconds.
eventually() {
  local what=$1 expected=$2 actual=""; shift 2
  for _ in $(seq 60); do
    actual=$("$@") || true
    [ "$actual" = "$expected" ] && break
    sleep 0.5
  done
  expect "$what" "$expected" "$actual"
}
field() { local name=$1; shift; body "$@" | jq -r "$name"; }
balance() { field .balancePaise GET /api/wallet "$1"; }
register() { field .accessToken POST /api/auth/register "" "{\"handle\":\"$1\",\"fullName\":\"$1\",\"password\":\"smoke-test-1\"}"; }

echo "Accounts"
ALICE=$(register "alice_$RUN"); BOB=$(register "bob_$RUN")
expect "no token, no wallet" 401 "$(status GET /api/wallet "")"
expect "wrong password is refused" 401 "$(status POST /api/auth/login "" "{\"handle\":\"alice_$RUN\",\"password\":\"wrong-password\"}")"
eventually "Alice's wallet opens" 0 balance "$ALICE"
eventually "Bob's wallet opens" 0 balance "$BOB"

echo "Top-ups"
body POST /api/topups "$ALICE" '{"amountPaise":10000000}' "t1-$RUN" >/dev/null
body POST /api/topups "$ALICE" '{"amountPaise":10000000}' "t2-$RUN" >/dev/null
eventually "2 x Rs 1,00,000 arrive" 20000000 balance "$ALICE"
FAILED=$(field .id POST /api/topups "$ALICE" '{"amountPaise":10099}' "t3-$RUN")
eventually "a declined top-up fails" FAILED field .status GET "/api/topups/$FAILED" "$ALICE"

echo "Transfers"
SMALL="{\"toHandle\":\"bob_$RUN\",\"amountPaise\":25000,\"note\":\"lunch\"}"
expect "a small transfer completes at once" 201 "$(status POST /api/transfers "$ALICE" "$SMALL" "s-$RUN")"
expect "repeating it with the same key is fine" 201 "$(status POST /api/transfers "$ALICE" "$SMALL" "s-$RUN")"
expect "and Bob is paid only once" 25000 "$(balance "$BOB")"
expect "more than the balance is refused" 422 "$(status POST /api/transfers "$BOB" "{\"toHandle\":\"alice_$RUN\",\"amountPaise\":99999}" "b-$RUN")"
LARGE=$(field .id POST /api/transfers "$ALICE" "{\"toHandle\":\"bob_$RUN\",\"amountPaise\":1500000}" "l-$RUN")
eventually "Rs 15,000 passes the fraud check" COMPLETED field .status GET "/api/transfers/$LARGE" "$ALICE"
HUGE=$(field .id POST /api/transfers "$ALICE" "{\"toHandle\":\"bob_$RUN\",\"amountPaise\":15000000}" "h-$RUN")
eventually "Rs 1,50,000 is rejected" REJECTED field .status GET "/api/transfers/$HUGE" "$ALICE"
expect "and Alice has her money back" 18475000 "$(balance "$ALICE")"

echo "Withdrawals"
GOOD=$(field .id POST /api/withdrawals "$ALICE" '{"amountPaise":475000}' "w1-$RUN")
eventually "a withdrawal completes" COMPLETED field .status GET "/api/withdrawals/$GOOD" "$ALICE"
BAD=$(field .id POST /api/withdrawals "$ALICE" '{"amountPaise":50099}' "w2-$RUN")
eventually "a declined payout fails" FAILED field .status GET "/api/withdrawals/$BAD" "$ALICE"
expect "and its money is back" 18000000 "$(balance "$ALICE")"
POOR=$(field .id POST /api/withdrawals "$BOB" '{"amountPaise":9000000}' "w3-$RUN")
eventually "withdrawing too much fails" FAILED field .status GET "/api/withdrawals/$POOR" "$BOB"

echo "Everything else"
notified() { field 'map(select(.title != null)) | length > 1' GET /api/notifications "$BOB"; }
eventually "Bob has notifications" true notified
answered() { field '.answer | length > 0' POST /api/assistant/chat "$ALICE" '{"message":"How much did I send this month?"}'; }
eventually "the assistant answers" true answered
expect "the books balance" true "$(field .ok GET /api/wallet/reconciliation "$ALICE")"
echo "PASS"
