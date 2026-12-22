#!/usr/bin/env bash
# Compares settings of wallet-service, changing one thing at a time. Prints one line per measurement.
#
#   ./scripts/benchmarks.sh                       all experiments, 3 rounds
#   ./scripts/benchmarks.sh "normal pool-20" 1    only these, 1 round
#
# Every round tries all settings once. Doing the same setting three times in a row would be unfair: the tables
# grow all the time, so whatever comes last would look slower. Don't use the computer while this runs.
set -euo pipefail
cd "$(dirname "$0")/.."

EXPERIMENTS=${1:-normal pool-5 pool-20 pool-40 virtual-threads trace-10-percent shop-unsplit shop-16-shards shop-unsplit-slow-commit shop-16-shards-slow-commit}
ROUNDS=${2:-3}

k6() {
  docker run --rm --network taktpay_default -v "$PWD/loadtest:/loadtest:ro" "${@:2}" grafana/k6:2.4.0 run -q "/loadtest/$1" 2>&1
}
throughput() { k6 throughput.js -e WARMUP=25 -e MEASURE=20 "$@" | grep RESULT | sed 's/RESULT //'; }
# 1,000 transfers at the same moment. Prints k6's line with the median and p95.
burst() { k6 transfers.js | grep -E '^ *transfer_time' | grep -oE '(med|p\(95\))=[^ ]+' | xargs; }

# Makes PostgreSQL wait this many microseconds before each commit is written. A production database often waits a
# few milliseconds there, because the data must also reach a second machine.
slow_commits() {
  docker compose exec -T postgres psql -qU taktpay -d postgres >/dev/null <<SQL
alter system set commit_delay = $1;
alter system set commit_siblings = 0;
select pg_reload_conf();
SQL
}

for round in $(seq "$ROUNDS"); do
  for experiment in $EXPERIMENTS; do
    pool=10; virtual=false; tracing=1.0; shop=(); commit_delay=0
    case $experiment in
      normal) ;;
      pool-*) pool=${experiment#pool-} ;;
      virtual-threads) virtual=true ;;
      trace-10-percent) tracing=0.1 ;;
      shop-unsplit*) shop=(-e SHARDS=0) ;;
      shop-16-shards*) shop=(-e SHARDS=16) ;;
      *) echo "Unknown experiment: $experiment"; exit 1 ;;
    esac
    [[ $experiment != *slow-commit ]] || commit_delay=5000
    slow_commits $commit_delay
    # Always a fresh container, so that every measurement starts under the same conditions.
    WALLET_DB_POOL_SIZE=$pool WALLET_VIRTUAL_THREADS=$virtual TRACE_SAMPLING=$tracing \
      docker compose up -d --no-build --no-deps --force-recreate --wait wallet-service >/dev/null 2>&1
    echo "round $round | $experiment | $(throughput "${shop[@]}")"
    [ ${#shop[@]} -gt 0 ] || echo "round $round | $experiment | burst of 1,000: $(burst)"
  done
done
slow_commits 0
docker compose up -d --no-build --no-deps --wait wallet-service >/dev/null 2>&1 # back to the normal settings
