#!/usr/bin/env bash
# Builds the jars and the sandbox image dsa-runner:latest.
set -euo pipefail
cd "$(dirname "$0")/.."
source scripts/env.sh
mvn -q -pl agent,runner -am package -DskipTests
"$DOCKER" build -f docker/Dockerfile -t "${DSAVIZ_IMAGE:-dsa-runner:latest}" .
