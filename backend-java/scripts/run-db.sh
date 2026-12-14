#!/usr/bin/env bash
# Starts AlgoTrack's PostgreSQL in Docker on 127.0.0.1:5432 (data kept in the algotrack-pgdata
# volume). Safe to run again: does nothing if it is already running.
#   scripts/run-db.sh            # start
#   scripts/run-db.sh stop       # stop (data is kept)
set -euo pipefail
cd "$(dirname "$0")/.."
source scripts/env.sh >/dev/null
DOCKER_BIN="${DOCKER:-docker}"
NAME=algotrack-db
PASSWORD="${ALGOTRACK_DB_PASSWORD:-algotrack}"

if [[ "${1:-}" == "stop" ]]; then
  "$DOCKER_BIN" stop "$NAME" >/dev/null && echo "stopped $NAME"
  exit 0
fi

if ! "$DOCKER_BIN" info >/dev/null 2>&1; then
  echo "Docker is not running. Start Docker Desktop (open -a Docker) and try again." >&2
  exit 1
fi

if [[ "$("$DOCKER_BIN" inspect -f '{{.State.Running}}' "$NAME" 2>/dev/null || true)" == "true" ]]; then
  exit 0
fi
if "$DOCKER_BIN" inspect "$NAME" >/dev/null 2>&1; then
  "$DOCKER_BIN" start "$NAME" >/dev/null
else
  "$DOCKER_BIN" run -d --name "$NAME" \
    -e POSTGRES_USER=algotrack -e POSTGRES_PASSWORD="$PASSWORD" -e POSTGRES_DB=algotrack \
    -p 127.0.0.1:5432:5432 -v algotrack-pgdata:/var/lib/postgresql/data \
    postgres:17-alpine >/dev/null
fi
for _ in $(seq 1 60); do
  if "$DOCKER_BIN" exec "$NAME" pg_isready -U algotrack -d algotrack >/dev/null 2>&1; then
    echo "PostgreSQL is ready on 127.0.0.1:5432"
    exit 0
  fi
  sleep 1
done
echo "PostgreSQL did not become ready; see: $DOCKER_BIN logs $NAME" >&2
exit 1
