#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
for tool in python3 java javac docker git; do command -v "$tool" >/dev/null; done
python3 -c 'import sys; assert sys.version_info >= (3, 10), "Python 3.10+"'
javac -version 2>&1 | grep -E '^javac 21([.]|$)'
endpoint=${DOCKER_HOST:-$(docker context inspect --format '{{.Endpoints.docker.Host}}')}
[[ "$endpoint" == unix://* ]] || { echo '로컬 Docker Unix socket 필요'; exit 1; }
docker compose version
docker info --format '{{.ServerVersion}}'
docker compose -f compose.yml config -q
../../gradlew -p ../.. -I "$PWD/lab.gradle" labClasspath --no-daemon
baseline=$(mktemp -d "$PWD/.baseline.XXXXXX")
trap 'rm -rf "$baseline"' EXIT
git -C ../.. archive 99b8e38 build.gradle settings.gradle src/main | tar -xf - -C "$baseline"
../../gradlew -p "$baseline" -I "$PWD/lab.gradle" -PlabDir="$PWD/.legacy" labClasspath --no-daemon
javac -proc:none -parameters -cp "$(cat .classpath)" -d .classes Lab.java Probe.java
if [[ ! -f .state ]]; then
    python3 -c 'import uuid; print("pabomlab"+uuid.uuid4().hex)' > .state
fi
project=$(cat .state)
[[ "$project" =~ ^pabomlab[0-9a-f]{32}$ ]] || exit 1
docker compose -p "$project" -f compose.yml up -d --wait --wait-timeout 180
docker compose -p "$project" -f compose.yml exec -T mysql sh -c 'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" mysql -uroot' <<'SQL'
CREATE DATABASE IF NOT EXISTS pabom_lab_d;
GRANT ALL ON pabom_lab_d.* TO 'lab'@'%';
SQL
echo "실험 환경 준비 완료 $project"
