#!/usr/bin/env bash
set -Eeuo pipefail
umask 027

[[ $# == 5 && $EUID == 0 ]] || { echo "Usage (root): $0 JAR CHECKSUM UNIT SHA RUN_NUMBER" >&2; exit 2; }
artifact=$1 checksum=$2 unit=$3 sha=$4 run_number=$5
[[ $sha =~ ^[0-9a-f]{40}$ && $run_number =~ ^[1-9][0-9]{0,14}$ ]]
root=/opt/pabom-prod
service=pabom-prod.service
env_file=/etc/pabom/pabom-prod.env
approval=/etc/pabom/approved-prod-migration
internal=http://127.0.0.1:8081/api/v1/health
external=https://api.pabom.app/api/v1/health
activated=false
safe_rollback=false
previous=
watermark="$root/deploy-order"

# SSM 재호출과 수동 실행도 같은 호스트 락을 사용한다.
exec 9>/run/lock/pabom-prod-deploy.lock
flock -n 9
echo "Production deployment started: $sha"

health() {
  local response
  response=$(curl -fsS --connect-timeout 3 --max-time 5 -w '\n%{http_code}' "$1" 2>/dev/null) || return 1
  [[ ${response##*$'\n'} == 200 ]] &&
    jq -e '.status == "UP"' <<< "${response%$'\n'*}" >/dev/null
}

wait_for_health() {
  local attempt
  for ((attempt=1; attempt<=30; attempt++)); do
    if systemctl is-active --quiet "$service" && health "$internal" && health "$external"; then
      return 0
    fi
    sleep 3
  done
  return 1
}

activate() {
  local link="$root/.current.$$"
  ln -s -- "$1" "$link" && mv -Tf -- "$link" "$root/current"
}

flyway_check() {
  # systemd가 서비스와 동일한 형식으로 환경 파일을 읽는다.
  systemd-run --quiet --wait --pipe --collect     -p "EnvironmentFile=$env_file" -p User=pabom-prod -p RuntimeMaxSec=60     /usr/bin/java -Dloader.main=com.pabom.backend.deployment.FlywayReleaseCheck     -cp "$1" org.springframework.boot.loader.launch.PropertiesLauncher "$2"
}

finish() {
  local result=$?
  trap - EXIT
  rm -f -- "$root/.current.$$" "$watermark.next"
  if ((result != 0)); then
    echo "Production deployment failed: $sha" >&2
    if $activated; then
      if $safe_rollback && flyway_check "$previous/app.jar" validate &&
          activate "$previous" && systemctl restart "$service" && wait_for_health; then
        echo "Previous release restored: ${previous##*/}" >&2
      else
        # 스키마 변경, 최초 배포 또는 복구 실패 시 실패한 서비스를 중지한다.
        systemctl stop "$service" || true
        echo "Healthy release unavailable. Previous release: ${previous:-none}. Manual recovery required." >&2
      fi
    fi
  fi
  exit "$result"
}
trap finish EXIT
trap 'exit 143' TERM
trap 'exit 130' INT

for command in aws curl jq java systemctl systemd-run sha256sum df stat cmp timeout; do
  command -v "$command" >/dev/null
done
[[ ! -L "$env_file" && $(stat -c '%u:%g:%a' "$env_file") == 0:0:600 ]]
id pabom-prod >/dev/null
cmp -s -- "$unit" "/etc/systemd/system/$service" || { echo "Install the bundled production unit first." >&2; exit 1; }
systemctl is-enabled --quiet "$service"
expected=$(tr -d '[:space:]' < "$checksum")
actual=$(sha256sum "$artifact" | cut -d ' ' -f1)
[[ $expected =~ ^[0-9a-f]{64}$ && $expected == "$actual" ]]
install -d -m 0755 "$root/releases"
if [[ -e "$watermark" ]]; then
  read -r last_run last_sha < "$watermark" || exit 1
  [[ $last_run =~ ^[1-9][0-9]{0,14}$ && $last_sha =~ ^[0-9a-f]{40}$ ]] || exit 1
  if ((run_number < last_run)) || { ((run_number == last_run)) && [[ $sha != "$last_sha" ]]; }; then
    echo "Superseded production deployment: $sha (run $run_number)." >&2
    exit 1
  fi
fi
available=$(df -PB1 "$root" | awk 'NR == 2 {print $4}')
size=$(stat -c %s "$artifact")
((available >= 2 * size + 268435456)) || { echo "Insufficient production disk space." >&2; exit 1; }

if [[ -L "$root/current" ]]; then
  previous=$(readlink -f "$root/current")
  [[ $previous =~ ^$root/releases/[0-9a-f]{40}$ && -f "$previous/app.jar" ]] || exit 1
else
  [[ ! -e "$root/current" ]] || exit 1
fi

# 신규 JAR을 시작하기 전에 연결, 필수 설정, 적용 이력 및 pending 상태를 검증한다.
# systemd 서비스 계정이 읽을 수 있는 운영 경로에서만 JAR을 실행한다.
release="$root/releases/$sha"
if [[ -f "$release/app.jar" ]]; then
  cmp -s -- "$artifact" "$release/app.jar" || { echo "Release SHA already exists with different bytes." >&2; exit 1; }
else
  install -d -m 0755 "$release"
  install -m 0644 "$artifact" "$release/app.jar.next"
  mv -T -- "$release/app.jar.next" "$release/app.jar"
fi
pending=$(flyway_check "$release/app.jar" inspect-prod)
[[ $pending =~ ^[0-9]+$ ]]
echo "Pending production migrations: $pending"

if ((pending > 0)); then
  # 모든 pending SQL·Java 변경에 릴리스별 수동 검토와 최근 RDS 스냅샷이 필요하다.
  if [[ ! -f "$approval" || -L "$approval" || $(stat -c '%u:%g:%a' "$approval") != 0:0:600 ]]; then
    echo "Pending migrations require a root-owned release approval and snapshot record." >&2
    exit 1
  fi
  read -r approved_sha db_instance snapshot extra < "$approval" || exit 1
  if [[ $approved_sha != "$sha" || -n $extra || ! $db_instance =~ ^[a-zA-Z0-9-]+$ || ! $snapshot =~ ^[a-zA-Z0-9-]+$ ]]; then
    echo "The migration approval record does not match this release or has invalid identifiers." >&2
    exit 1
  fi
  endpoint=$(flyway_check "$release/app.jar" endpoint) || exit 1
  read -r db_host db_port <<< "$endpoint" || exit 1
  [[ -n $db_host && $db_port =~ ^[0-9]+$ ]] || exit 1
  region=$(flyway_check "$release/app.jar" region) || exit 1
  instance=$(timeout 25 aws rds describe-db-instances --region "$region" --db-instance-identifier "$db_instance" --output json) || exit 1
  resource_id=$(jq -er --arg host "$db_host" --argjson port "$db_port" \
    '.DBInstances[0] | select(.Endpoint.Address == $host and .Endpoint.Port == $port and .Engine == "mysql") | .DbiResourceId' <<< "$instance") || exit 1
  metadata=$(timeout 25 aws rds describe-db-snapshots --region "$region" --db-snapshot-identifier "$snapshot" --output json) || exit 1
  # 스냅샷을 복사해도 원본 백업의 나이는 바뀌지 않는다.
  created=$(jq -er --arg instance "$db_instance" --arg resource "$resource_id" \
    '.DBSnapshots[0] | select(.Status == "available" and .SnapshotType == "manual" and .DBInstanceIdentifier == $instance and .DbiResourceId == $resource) | .OriginalSnapshotCreateTime // .SnapshotCreateTime' <<< "$metadata") || exit 1
  snapshot_epoch=$(date -d "$created" +%s) || exit 1
  age=$(( $(date +%s) - snapshot_epoch ))
  ((age >= 0 && age <= 86400)) || { echo "The approved RDS snapshot must be less than 24 hours old." >&2; exit 1; }
elif [[ -n "$previous" && "$previous" != "$release" ]] && flyway_check "$previous/app.jar" validate; then
  safe_rollback=true
fi

# 같은 파일시스템에서 링크를 원자적으로 교체하고 이전 릴리스를 보관한다.
# 지연된 SSM 명령이 이후 릴리스를 덮어쓰지 못하도록 활성화 시도 순서를 기록한다.
printf '%s %s\n' "$run_number" "$sha" > "$watermark.next"
mv -Tf -- "$watermark.next" "$watermark"
activate "$release" || exit 1
activated=true
systemctl restart "$service"
wait_for_health
flyway_check "$release/app.jar" validate
echo "Production deployment healthy: $sha"
