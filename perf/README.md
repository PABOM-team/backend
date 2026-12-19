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

## Events CSV 조회 방식 선택

Compose와 빌드를 시작 절차대로 준비한다. JVM은 터미널에서 아래 명령 중 하나로 시작한다. 방식 전환 시 현재 JVM을 `Ctrl+C`로 종료한다. 시작 로그의 `Perf Events CSV strategy=...`에서 적용값을 확인한다. 두 번째 인자는 B의 Fetch Size 또는 C·D의 Batch Size이며 기본값은 500이다. 후속 비교에서 100, 500, 1000을 전달할 수 있다.

```sh
./perf/run-app.sh A
./perf/run-app.sh B 500
./perf/run-app.sh C 500
./perf/run-app.sh D 500
```

| 방식 | 공통 Events SQL에 적용되는 변경 |
| --- | --- |
| A | 기존 forward-only statement와 `Integer.MIN_VALUE` Fetch Size |
| B | A와 동일한 SELECT. Connector/J `useCursorFetch=true`와 명시적 서버 측 prepare를 해당 statement에 적용하고 양수 Fetch Size 지정 |
| C | `ORDER BY e.occurred_at, e.id LIMIT ? OFFSET ?`. 첫 OFFSET은 0이며 반환 행 수만큼 증가 |
| D | SELECT에 `e.id AS event_id`를 추가하고 `ORDER BY e.occurred_at, e.id LIMIT ?`. 두 번째 페이지부터 `AND (e.occurred_at > ? OR (e.occurred_at = ? AND e.id > ?))` 추가 |

선택은 perf JVM 시작 시 고정된다. 기존 ADMIN 검증과 `ExportService.write`의 읽기 전용 트랜잭션, MySQL 기본 격리수준, 임시 CSV를 완성한 뒤 응답하는 처리 순서를 유지한다. B는 트랜잭션에 묶인 물리 연결에서 커서를 닫은 뒤 Connector/J 속성을 복원한다. C·D는 같은 연결과 스냅샷에서 페이지별 결과를 바로 CSV에 기록하고, 페이지가 배치 크기보다 작으면 종료한다. 결과 수가 배치 크기의 배수이면 빈 페이지를 한 번 더 조회한다. CSV 임시 파일을 클라이언트에 전송할 때는 조회 트랜잭션이 이미 종료된 상태다.

## CSV 정합성 검증

별도 터미널에서 저장소 루트 기준으로 Python 3.10 이상을 사용한다. `seed`는 매 실행마다 이전 CSV 실험 데이터를 교체한다. `10`, `50`, `100`, `filters`, `checks` 중 한 데이터 세트만 적재한다.

```sh
python3 perf/csv-baseline.py seed 10
python3 perf/csv-baseline.py plan --strategy A
python3 perf/csv-baseline.py verify 10

python3 perf/csv-baseline.py seed filters
python3 perf/csv-baseline.py verify filters
python3 perf/csv-baseline.py reset
```

필터와 배치 경계를 한 번에 확인하려면 `seed checks`를 실행한 뒤 각 JVM 모드에서 `verify checks --digest`를 실행한다. 0·499·500·501·1,000건의 코호트별 응답을 검증하며, 같은 마이크로초의 행이 여러 페이지에 걸친다. `verify 100 --digest`는 62,000건 전체 바이트의 SHA-256을 출력한다. 해시를 비교할 때는 같은 데이터 세트를 유지한 채 JVM 방식만 변경한다.

커서와 연결 진단이 필요하면 `PERF_CSV_DIAGNOSTICS=true ./perf/run-app.sh B 500`으로 시작한다. A·B·C·D의 실제 SQL과 B·C·D의 statement 수, auto-commit, 격리수준, 같은 MySQL 세션의 상태 카운터 차이가 로그에 표시된다. B에서 `Com_stmt_fetch` 증가로 서버의 커서 fetch를 확인할 수 있다. MySQL은 커서 결과를 내부 임시 테이블로 materialize하므로 결과가 커지면 서버 메모리 및 디스크 임시 테이블 사용도 함께 관찰한다. 상태 조회와 로그가 추가되므로 성능 측정에서는 진단을 끈다. [Connector/J 커서 설정](https://dev.mysql.com/doc/connector-j/en/connector-j-connp-props-performance-extensions.html) · [MySQL 서버 커서 제약](https://dev.mysql.com/doc/refman/8.4/en/cursor-restrictions.html)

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

`plan --strategy A|B|C|D --size 500`은 `SHOW INDEX`와 해당 모드의 기본 필터 SQL에 대한 `EXPLAIN ANALYZE`를 출력한다. C·D는 첫 페이지와 마지막 페이지 위치의 SQL을 각각 확인한다. A·B는 서버에서 해석하는 SQL이 같으며, B의 전송 방식은 세션 상태 카운터에서 확인한다. 기존 `events` 인덱스에는 `(occurred_at)`, `(user_id, occurred_at)`, `(event_name, occurred_at)`이 있다. `EXPLAIN ANALYZE`는 쿼리를 실행해 DB 캐시 상태를 바꿀 수 있으므로 비교 측정과 분리한다. [MySQL EXPLAIN ANALYZE](https://dev.mysql.com/doc/refman/8.4/en/explain.html)

기본 필터에서 A·B가 사용하는 SQL은 아래와 같다. C·D의 페이지 조건은 조회 방식 표와 같다. 요청에 cohort나 accountType이 있으면 기존 사용자 조건을 WHERE에 추가한다.

```sql
SELECT e.event_uid, e.event_name, e.source, e.device_id, e.session_id, e.screen_id,
       e.props_json, e.occurred_at, e.received_at, e.platform, e.clock_skew,
       u.id AS export_user_id, u.account_type, u.test_cohort
FROM events e LEFT JOIN users u ON u.id = e.user_id AND u.status <> 'WITHDRAWN'
WHERE e.occurred_at >= ? AND e.occurred_at < ?
  AND (u.id IS NULL OR u.account_type IN ('GENERAL', 'EVAL'))
ORDER BY e.occurred_at, e.id
```

MySQL 8.4의 62,000건 검증에서 관측한 계획과 세션 상태는 다음과 같다.

| 방식 | 관측 결과 |
| --- | --- |
| A | events 테이블 스캔과 정렬, users PK 단건 조회를 사용하는 nested-loop LEFT JOIN |
| B | A와 같은 실행 계획. 실제 다운로드에서 prepare 1회, fetch 125회, 내부 임시 테이블 1개 및 디스크 임시 테이블 1개 기록 |
| C | 첫 페이지는 `idx_events_occurred_at` 범위 스캔. OFFSET 61,500은 전체 62,000행 스캔·정렬과 조인 후 500행 반환 |
| D | 첫·마지막 페이지 모두 `idx_events_occurred_at` 범위 스캔. 마지막 페이지에서 시각과 PK 경계가 인덱스 범위에 적용돼 500행 처리 |

C·D는 500행 단위 조회 124회와 종료 확인 1회를 실행했다. 로그의 `autoCommit=false`, `isolation=4`와 요청당 HikariCP 연결 반환 2회는 관리자 권한 확인과 CSV 생성의 기존 트랜잭션 경계와 일치한다.

### 짧은 요청의 측정 방법

- k6는 기존 ACCESS JWT와 `Authorization: Bearer`로 요청한다. 200, UTF-8 BOM, CSV 헤더, 첨부 파일 이름, `Content-Length`, 전체 데이터 행 수와 정렬 순서를 검증한다. perf 전용 값으로 발급한 5분짜리 토큰은 로컬 k6 프로세스에만 전달한다.
- `csv_download_ms`는 `sending + waiting + receiving`, `csv_ttfb_ms`는 `waiting`, `csv_receiving_ms`는 첫 바이트 이후 응답 수신 시간이다. CSV 생성 후 전송을 시작하는 기존 컨트롤러에서는 CSV 생성 시간이 TTFB에 포함된다. 연결 대기·수립 시간은 별도 k6 지표로 확인할 수 있다. [k6 응답 타이밍](https://grafana.com/docs/k6/latest/javascript-api/k6-http/response/)
- `verify`는 CSV 단건 요청 전후의 Actuator 원시 누적값을 비교한다. `http_server_requests_seconds_sum`의 차이와 `_count` 증가 1로 서버 측 처리 시간을 얻는다. `hikaricp_connections_usage_seconds_sum`의 차이는 반환된 연결의 전체 점유 시간이며 `_count` 차이로 나누면 평균이다. 관측한 요청들은 각각 연결 2회 반환을 기록했다. 관리자 권한 조회와 CSV 트랜잭션을 합친 풀 단위 수치이므로 다른 HTTP 요청과 백그라운드 DB 작업이 섞이면 해석에 영향을 준다. HikariCP 사용 시간은 밀리초 단위로 기록하며 연결 반환 시 반영된다. 1초 수집 사이에 끝나는 요청도 누적값에는 남지만, Active/Pending 게이지와 히스토그램 p95·p99를 단건 시간으로 해석하면 안 된다. [Micrometer 타이머](https://docs.micrometer.io/micrometer/reference/concepts/timers.html) · [HikariCP Micrometer 기록](https://github.com/brettwooldridge/HikariCP/blob/dev/src/main/java/com/zaxxer/hikari/metrics/micrometer/MicrometerMetricsTracker.java)
- 같은 스냅샷에서 `jvm_gc_pause_seconds_count`와 `_sum`의 차이도 기록한다. JVM 전체의 GC 횟수와 일시정지 시간이며, 짧은 요청 전후 구간에 발생한 GC가 없으면 0으로 표시한다.
- Grafana HTTP 실패율은 PromQL의 0~1 비율을 `percentunit`으로 한 번만 변환한다. 축 범위도 0~1로 고정해 화면에서 0~100%를 표시한다. [Grafana 축 설정](https://grafana.com/docs/grafana/latest/visualizations/panels-visualizations/visualizations/time-series/)

| HikariCP 항목 | `perf` | 저장소 `prod` 기본값 |
| --- | --- | --- |
| 풀 최대 / 최소 유휴 | 5 / 1 고정 | 5 / 1 |
| 획득 / 검증 타임아웃 | 30초 / 5초 | 30초 / 5초 |
| 유휴 제한 / 최대 수명 | 10분 / 30분 | 10분 / 30분 |

`perf`의 타임아웃과 수명은 HikariCP 6.3.3 기본값을 사용한다. `prod`는 같은 기본값을 선언하며 배포 환경변수로 덮어쓸 수 있다. 실제 운영 값은 조회하지 않았다. [HikariCP 6.3.3 기본값](https://github.com/brettwooldridge/HikariCP/blob/HikariCP-6.3.3/src/main/java/com/zaxxer/hikari/HikariConfig.java)

기존 테스트의 스킵 1건은 `CareGuidelinePr2IntegrationTest.measuresReadQueriesWithH2Statistics()`다. `PABOM_QUERY_BENCHMARK=1`일 때만 실행되는 H2 조회 벤치마크다.

## 후속 비교 측정

1. 규모별로 데이터를 한 번 적재하고 같은 MySQL 인스턴스와 데이터 상태를 유지한다. 초기 DB 예열은 동일한 62일 범위 조회로 수행한다. Docker와 JVM 리소스, 동시 요청 수, 타임아웃을 고정하고 진단 로그·EXPLAIN은 측정 밖에서 실행한다.
2. 사전 예열은 모드별 10회로 시작한다. 다운로드 시간과 TTFB의 최근 3회 중앙값을 직전 3회와 비교해 하락 추세가 남는지 확인하고 연결 점유 시간과 GC도 함께 기록한다. 예열이 가장 오래 필요한 모드에 맞춰 공통 예열 횟수와 요청 간격을 고정한다. 본 측정에서는 재시작한 JVM마다 그 횟수와 간격을 동일하게 적용하고 예열 샘플은 제외한다.
3. 규모당 다섯 라운드에서 모드별 본 측정 1회씩 기록한다. 순서는 `A→B→D→C`, `B→C→A→D`, `C→D→B→A`, `D→A→C→B`, `A→C→D→B`로 사전에 정한다. 방식 전환마다 JVM과 풀을 같은 방식으로 시작하고 DB는 유지한다.
4. 동일한 조건으로 A도 다시 측정해 기존 2회 예열 결과와 구분한다. 비교표는 동일 절차의 샘플로 작성하고 원시 결과를 보존한다.
