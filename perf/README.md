# 운영 CSV 조회 성능 실험 환경

macOS Docker Desktop에서 MySQL, Prometheus, Grafana를 실행하고 Spring Boot와 k6는 호스트에서 실행한다. Docker Desktop 리소스는 CPU 4코어, 메모리 6GB로 설정한다. Java 21, Docker Compose, k6가 필요하다.

| 구성 요소 | 호스트 포트 | 설정 |
| --- | --- | --- |
| MySQL 8.4 | `127.0.0.1:13307` | 2코어, 2GiB, `pabom_perf` 스키마 |
| Spring Boot API | `127.0.0.1:18080` | `perf` 프로파일, `-Xmx512m`, HikariCP 최대 5 / 최소 유휴 1 |
| Spring Boot Actuator | `127.0.0.1:19080` | `health`, `prometheus` 노출 |
| Prometheus v3.13.7 | `127.0.0.1:19090` | 512MiB, 1초 간격 수집, 900ms 스크레이프 타임아웃, 7일 보존 |
| Grafana 13.4.0 | `127.0.0.1:13000` | 512MiB, 로컬 익명 Viewer, 데이터소스·대시보드 자동 등록 |

Compose 프로젝트 이름은 `pabom-perf`다. 컨테이너와 저장 볼륨은 `pabom-perf-`, `pabom-perf_` 접두사를 각각 사용한다. MySQL과 모니터링 컨테이너는 별도 브리지 네트워크를 사용한다. Compose의 `--env-file /dev/null`은 저장소의 `.env` 자동 로드를 건너뛴다.

JVM은 아래 런처로 시작한다. 런처는 셸 환경과 외부 Spring 설정을 제외하고 macOS `sandbox-exec`로 JVM의 발신 연결을 `127.0.0.1:13307`에만 허용한다. `perf` 설정은 로컬 전용 DB·서명 값을 사용하고 OAuth 및 Expo 자격증명을 비워둔다. AWS 설정 파일과 인스턴스 메타데이터 조회도 비활성화한다. Docker의 Prometheus는 Docker Desktop의 `host.docker.internal`을 통해 Actuator를 수집한다. [Docker Desktop 네트워크](https://docs.docker.com/desktop/features/networking/networking-how-tos/)

## 시작과 종료

저장소 루트에서 실행한다. 첫 시작에는 공식 Docker 이미지와 빌드 의존성을 내려받을 수 있다.

```sh
docker --context desktop-linux compose -p pabom-perf --env-file /dev/null -f docker-compose.perf.yml --profile perf up -d --wait
./gradlew bootJar --no-daemon
./perf/run-app.sh
```

Flyway가 기존 마이그레이션을 전용 스키마에 적용하고 Hibernate가 스키마를 검증한다. JVM은 포그라운드에서 실행된다. 종료할 때 JVM 터미널에서 `Ctrl+C`를 누른 뒤 다음 명령을 실행한다. 실험용 볼륨은 다음 실행에 재사용된다.

```sh
docker --context desktop-linux compose -p pabom-perf --env-file /dev/null -f docker-compose.perf.yml --profile perf down
```

## 확인

별도 터미널에서 실행한다. k6 스모크는 API와 DB 상태 및 미인증 CSV 요청의 HTTP 401을 확인한다.

```sh
docker --context desktop-linux compose -p pabom-perf --env-file /dev/null -f docker-compose.perf.yml --profile perf ps
docker --context desktop-linux compose -p pabom-perf --env-file /dev/null -f docker-compose.perf.yml --profile perf exec -T mysql \
  sh -c 'MYSQL_PWD="$MYSQL_PASSWORD" mysql -h 127.0.0.1 -u "$MYSQL_USER" "$MYSQL_DATABASE" -e "SELECT version, success FROM flyway_schema_history ORDER BY installed_rank"'

K6_NO_USAGE_REPORT=true k6 run perf/smoke.js
curl -fsS http://127.0.0.1:19080/actuator/health
curl -fsS http://127.0.0.1:19080/actuator/prometheus
curl -fsSG http://127.0.0.1:19090/api/v1/query --data-urlencode 'query=up{job="pabom-perf"}'
curl -fsSG http://127.0.0.1:13000/api/datasources/proxy/uid/pabom-perf-prometheus/api/v1/query \
  --data-urlencode 'query=up{job="pabom-perf"}'
```

- Prometheus [Targets](http://127.0.0.1:19090/targets)에서 `pabom-perf`가 UP인지 확인한다.
- Grafana [PABOM CSV 성능 실험](http://127.0.0.1:13000/d/pabom-csv-perf)에서 JVM Heap, GC 횟수·일시정지 시간, 프로세스 CPU, HikariCP Active/Idle/Pending 및 평균 연결 사용 시간, HTTP 평균·p95·p99와 실패율을 확인한다.
- HTTP 실패율은 완료 요청 중 4xx·5xx의 비율이다. 백분위는 HTTP 히스토그램 버킷에서 계산한 근사치다. HTTP 경로에서 `/api/v1/admin/exports/{type}`을 선택하면 CSV API 요청만 집계한다. 같은 경로의 `events`와 `metrics`는 측정 시간대를 나누거나 k6 결과에서 구분한다.
- GC 및 HTTP 시계열은 관련 이벤트가 발생한 뒤 표시된다. 연결 사용 시간과 HTTP 지연·실패율은 해당 구간에 완료 요청이나 반환된 연결이 없으면 값이 비어 있을 수 있다.

## CSV Baseline 검증

Compose와 JVM을 시작한 뒤 저장소 루트에서 Python 3.10 이상으로 실행한다. `seed`는 매 실행마다 이전 CSV 실험 데이터를 교체한다. `10`, `50`, `100`, `filters` 중 한 데이터 세트만 적재한다.

```sh
python3 perf/csv-baseline.py seed 10
python3 perf/csv-baseline.py plan
python3 perf/csv-baseline.py verify 10

python3 perf/csv-baseline.py seed filters
python3 perf/csv-baseline.py verify filters
python3 perf/csv-baseline.py reset
```

`seed`, `verify`, `plan`, `reset`은 Docker Desktop의 `pabom-perf` 프로젝트에 있는 MySQL만 사용한다. 컨테이너의 DB·사용자 환경변수와 SQL 세션의 실제 스키마·사용자를 모두 검사한다. `seed`와 `reset`은 세션 잠금 아래 하나의 트랜잭션에서 전용 `provider_id`와 `event_uid` 접두사의 행만 초기화한다. `seed`는 기본 CSV 조회 행 수가 기대값과 일치할 때 커밋한다.

### 데이터 분포 및 조회 계약

KST `2026-09-01`부터 `2026-11-01`까지 총 62일 동안 사용자마다 매일 10건을 생성한다. seed `20261219`로 시각, 속성값, 플랫폼을 결정하며 매일 KST 정오에는 모든 사용자가 같은 시각의 이벤트를 한 건씩 갖는다. 일반 사용자 중 80%는 GENERAL, 20%는 EVAL이다. 별도의 ADMIN 계정은 이벤트를 생성하지 않는다. 이벤트 UID와 시각·속성은 재현되며, DB에서 새로 할당하는 사용자 PK에 따라 CSV의 가명 `user_key`는 재생성 시 달라질 수 있다.

| DAU | EV-04 CLIENT | EV-08 CLIENT | EV-10 SERVER | EV-12 SERVER | 실제 기본 CSV 행 수 |
| --- | --- | --- | --- | --- | --- | --- |
| 10 | 10 | 1,230 | 3,100 | 1,860 | 6,200 |
| 50 | 50 | 6,150 | 15,500 | 9,300 | 31,000 |
| 100 | 100 | 12,300 | 31,000 | 18,600 | 62,000 |

`events` CSV는 KST 날짜 범위를 UTC의 시작 포함·종료 제외 구간으로 변환한다. `events.user_id`는 탈퇴하지 않은 `users`에 LEFT JOIN하며, 기본 조회에는 GENERAL·EVAL 및 연결 가능한 사용자가 없는 이벤트가 포함된다. 결과는 `occurred_at`, `events.id` 오름차순으로 정렬된다. 이벤트 UID는 삽입 순서에 따라 발급하므로 DB의 동시각 정렬이 달라지면 기대 UID 순서와 차이가 발생한다.

필터 데이터는 GENERAL·EVAL·TEAM·DEMO·TESTER_NONKEEPER, 탈퇴·익명 이벤트와 조회 범위 바깥 경계 2건을 포함한다. 실제 CSV 행 수는 기본 4건, `includeExcluded=true` 7건, `cohort=PERF_FILTER_A` 2건, `includeExcluded=true&cohort=PERF_FILTER_A&accountType=TEAM` 1건이었다. 기존 Bearer 인증에서 일반 사용자 403과 미인증 401도 검증했다.

### 실행 계획 확인

`plan`은 `SHOW INDEX`로 `events`와 `users`의 인덱스를 출력하고 `ExportRepository.events`의 기본 조회 SQL에 대해 `EXPLAIN ANALYZE`를 실행한다. `events`에서 `(occurred_at)`, `(user_id, occurred_at)`, `(event_name, occurred_at)` 인덱스가 확인됐다. 세 규모 모두 이벤트 테이블을 스캔하고 `occurred_at, id`로 정렬했다. 6,200건에서는 LEFT hash join과 `users` 스캔, 31,000·62,000건에서는 nested-loop LEFT JOIN과 `users.PRIMARY` 단건 조회가 관측됐다. 이 결과는 전체 이벤트가 요청 범위에 포함된 가상 데이터에서 나온 실행 계획이다. `EXPLAIN ANALYZE`는 쿼리 자체를 실행하므로 비교 측정 구간과 분리한다. [MySQL EXPLAIN ANALYZE](https://dev.mysql.com/doc/refman/8.4/en/explain.html)

### 짧은 요청의 측정 방법

- k6는 기존 ACCESS JWT와 `Authorization: Bearer`로 요청한다. 200, UTF-8 BOM, CSV 헤더, 첨부 파일 이름, `Content-Length`, 전체 데이터 행 수와 정렬 순서를 검증한다. perf 전용 값으로 발급한 5분짜리 토큰은 로컬 k6 프로세스에만 전달한다.
- `csv_download_ms`는 `sending + waiting + receiving`, `csv_ttfb_ms`는 `waiting`, `csv_receiving_ms`는 첫 바이트 이후 응답 수신 시간이다. CSV 생성 후 전송을 시작하는 기존 컨트롤러에서는 CSV 생성 시간이 TTFB에 포함된다. 연결 대기·수립 시간은 별도 k6 지표로 확인할 수 있다. [k6 응답 타이밍](https://grafana.com/docs/k6/latest/javascript-api/k6-http/response/)
- `verify`는 CSV 단건 요청 전후의 Actuator 원시 누적값을 비교한다. `http_server_requests_seconds_sum`의 차이와 `_count` 증가 1로 서버 측 처리 시간을 얻는다. `hikaricp_connections_usage_seconds_sum`의 차이는 반환된 연결의 전체 점유 시간이며 `_count` 차이로 나누면 평균이다. 관측한 요청들은 각각 연결 2회 반환을 기록했다. 관리자 권한 조회와 CSV 트랜잭션을 합친 풀 단위 수치이므로 다른 HTTP 요청과 백그라운드 DB 작업이 섞이면 해석에 영향을 준다. HikariCP 사용 시간은 밀리초 단위로 기록하며 연결 반환 시 반영된다. 1초 수집 사이에 끝나는 요청도 누적값에는 남지만, Active/Pending 게이지와 히스토그램 p95·p99를 단건 시간으로 해석하면 안 된다. [Micrometer 타이머](https://docs.micrometer.io/micrometer/reference/concepts/timers.html) · [HikariCP Micrometer 기록](https://github.com/brettwooldridge/HikariCP/blob/dev/src/main/java/com/zaxxer/hikari/metrics/micrometer/MicrometerMetricsTracker.java)

| HikariCP 항목 | `perf` | 저장소 `prod` 기본값 |
| --- | --- | --- |
| 풀 최대 / 최소 유휴 | 5 / 1 고정 | 5 / 1 |
| 획득 / 검증 타임아웃 | 30초 / 5초 | 30초 / 5초 |
| 유휴 제한 / 최대 수명 | 10분 / 30분 | 10분 / 30분 |

`perf`의 타임아웃과 수명은 HikariCP 6.3.3 기본값을 사용한다. `prod`는 같은 기본값을 선언하며 배포 환경변수로 덮어쓸 수 있다. 실제 운영 값은 조회하지 않았다. [HikariCP 6.3.3 기본값](https://github.com/brettwooldridge/HikariCP/blob/HikariCP-6.3.3/src/main/java/com/zaxxer/hikari/HikariConfig.java)

기존 테스트의 스킵 1건은 `CareGuidelinePr2IntegrationTest.measuresReadQueriesWithH2Statistics()`다. `PABOM_QUERY_BENCHMARK=1`일 때만 실행되는 H2 조회 벤치마크다.

## 후속 측정 조건

A는 기존 JDBC Row-by-Row Streaming, B는 Server-side Cursor Streaming, C는 OFFSET Pagination, D는 Keyset Pagination이다. `verify`는 단건 검증용이다. 이후 비교에서는 동일한 리소스, 데이터 규모, 동시 요청 수, 타임아웃을 적용해 각 조합을 5회 측정하고 워밍업 구간을 결과에서 제외한다.
