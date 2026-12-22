# Small helpers for the demo scripts. Use them with: source scripts/common.sh
API=${API:-http://localhost:8080}
command -v jq >/dev/null || { echo "Please install jq first: sudo apt install jq"; exit 1; }

# call METHOD PATH TOKEN [BODY] [IDEMPOTENCY_KEY]. Prints the response body, fails on an HTTP error.
call() {
  local args=(-sS --fail --max-time 10 -X "$1" "$API$2" -H "Content-Type: application/json")
  [ -n "$3" ] && args+=(-H "Authorization: Bearer $3")
  [ -n "${4:-}" ] && args+=(-d "$4")
  [ -n "${5:-}" ] && args+=(-H "Idempotency-Key: $5")
  curl "${args[@]}"
}

# register HANDLE FULL_NAME. Prints the access token.
register() {
  call POST /api/auth/register "" \
    "{\"handle\":\"$1\",\"fullName\":\"$2\",\"password\":\"demo-password-1\"}" | jq -r .accessToken
}

balance() { call GET /api/wallet "$1" 2>/dev/null | jq -r .balancePaise; }

rupees() { echo "₹$(($1 / 100))"; }

# wait_for DESCRIPTION COMMAND... : repeats the command until it succeeds, for at most 2 minutes.
wait_for() {
  local what=$1; shift
  for _ in $(seq 120); do
    if "$@"; then return 0; fi
    sleep 1
  done
  echo "Gave up waiting for: $what"; exit 1
}

# inside SERVICE URL [JSON_BODY]: calls a page that the gateway doesn't forward, from inside the container.
inside() {
  local args=(-qO-)
  [ -n "${3:-}" ] && args+=(--header "Content-Type: application/json" --post-data "$3")
  docker compose exec -T "$1" wget "${args[@]}" "$2" </dev/null
}

# metric SERVICE PORT PATTERN. Prints the value of the first metric that matches, as a whole number.
metric() {
  inside "$1" "http://localhost:$2/actuator/prometheus" | grep -E "$3" | head -n 1 | awk '{printf "%d", $NF}'
}
