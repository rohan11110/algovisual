#!/usr/bin/env bash
# Builds everything, starts PostgreSQL (scripts/run-db.sh) and the API on http://127.0.0.1:8080
# with the Docker sandbox.
#   scripts/run-api.sh                      # docker sandbox (needs scripts/build-image.sh once)
#   DSAVIZ_MODE=local scripts/run-api.sh    # UNSANDBOXED subprocess, for your own code only
# Extra arguments are passed to Spring Boot, e.g. --server.port=9090
set -euo pipefail
cd "$(dirname "$0")/.."
source scripts/env.sh
mvn -q package -DskipTests
# AlgoTrack accounts live in PostgreSQL (Docker); skip with ALGOTRACK_DB_URL pointing elsewhere.
if [[ -z "${ALGOTRACK_DB_URL:-}" ]]; then scripts/run-db.sh; fi
RUNTIME="${DSAVIZ_RUNTIME:-runsc}"
if [[ "$(uname)" == "Darwin" && -z "${DSAVIZ_RUNTIME:-}" ]]; then
  RUNTIME=runc
  echo "macOS: gVisor (runsc) is not available in Docker Desktop; using runc. Do not expose this server publicly." >&2
fi
exec "$JAVA_HOME/bin/java" -jar api/target/dsaviz-api.jar \
  --dsaviz.sandbox.mode="${DSAVIZ_MODE:-docker}" \
  --dsaviz.sandbox.docker-runtime="$RUNTIME" \
  --dsaviz.sandbox.docker-binary="${DOCKER:-}" \
  "$@"
