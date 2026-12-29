#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
[[ -f .state ]] || exit 0
project=$(cat .state)
[[ "$project" =~ ^pabomlab[0-9a-f]{32}$ ]] || exit 1
endpoint=${DOCKER_HOST:-$(docker context inspect --format '{{.Endpoints.docker.Host}}')}
[[ "$endpoint" == unix://* ]] || exit 1
docker compose -p "$project" -f compose.yml down --volumes
rm .state
