#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
./setup.sh
project=$(cat .state)
port() {
    local address
    address=$(docker compose -p "$project" -f compose.yml port "$1" "$2")
    [[ "$address" =~ ^127[.]0[.]0[.]1:([0-9]+)$ ]] || exit 1
    echo "${BASH_REMATCH[1]}"
}
mysql=$(port mysql 3306)
s3=$(port s3 4566)
if [[ "${1:-}" == probes ]]; then
    shift
    exec python3 probes.py "$@" --mysql "$mysql" --s3 "$s3"
fi
exec python3 run.py "$@" --mysql "$mysql" --s3 "$s3"
