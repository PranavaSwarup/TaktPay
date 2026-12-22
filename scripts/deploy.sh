#!/usr/bin/env bash
# Runs on the server. CI unpacks each release into /opt/taktpay/releases/<tag> and then calls:
#   deploy.sh <tag>
# It starts that release and waits until every service is healthy. If one isn't, it goes back to the
# release that worked before.
set -euo pipefail

HOME_DIR=/opt/taktpay
TAG=${1:?usage: deploy.sh <tag>}
PREVIOUS=$(cat "$HOME_DIR/current" 2>/dev/null || true)

start() {
  # Always run from the same folder. If the path changed, Compose would restart Postgres on every deploy.
  mkdir -p "$HOME_DIR/app"
  cp -rT "$HOME_DIR/releases/$1" "$HOME_DIR/app"
  cd "$HOME_DIR/app"
  export TAG=$1
  local compose=(docker compose --env-file "$HOME_DIR/.env" -f docker-compose.yml -f docker-compose.prod.yml)
  "${compose[@]}" pull --quiet && "${compose[@]}" up -d --remove-orphans --wait --wait-timeout 420 \
    && "${compose[@]}" kill -s HUP prometheus # HUP tells Prometheus to read its settings again
}

if start "$TAG"; then
  echo "$TAG" > "$HOME_DIR/current"
  echo "Deployed $TAG"
  # Free the disk: remove images no container uses, and all but the five newest releases.
  docker image prune -af --filter "until=72h" >/dev/null
  cd "$HOME_DIR/releases" && ls -1t | tail -n +6 | grep -vxF -e "$TAG" -e "${PREVIOUS:-none}" | xargs -r rm -rf
  exit 0
fi

echo "$TAG is not healthy:"
docker compose -p taktpay ps -a
if [ -n "$PREVIOUS" ] && [ "$PREVIOUS" != "$TAG" ]; then
  echo "Going back to $PREVIOUS"
  start "$PREVIOUS"
fi
exit 1
