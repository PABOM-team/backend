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
- HTTP 실패율은 완료 요청 중 4xx·5xx의 비율이다. HTTP 평균·p95·p99와 실패율은 최근 30초를 표시한다. 1초 스크레이프에서 만들어질 수 있는 약 4초 창보다 길게 잡아 5초 간격 요청 사이의 공백을 줄인다. HTTP 경로에서 `/api/v1/admin/exports/{type}`을 선택하면 CSV API 요청만 집계한다. 기존 큰따옴표 쿼리에 Grafana 정규식 치환값을 넣으면 Prometheus가 `\{`를 잘못된 문자열 이스케이프로 처리해 HTTP 400을 반환했다. 백틱 원시 문자열은 `\{`, `\}`를 정규식으로 전달한다. 최근 30초에 완료 요청이 없으면 지연과 실패율에 값이 표시되지 않을 수 있다. 같은 경로의 `events`와 `metrics`는 측정 시간대를 나누거나 k6 결과에서 구분한다.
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

## 본 측정 자동화

별도로 띄운 perf JVM을 먼저 종료한다. 저장소 루트에서 한 명령으로 JAR 빌드, perf Compose 시작, 데이터 적재, JVM 기동·종료, k6 요청, 결과 집계를 실행한다.

```sh
python3 perf/csv-benchmark.py
```

- `--print-plan`은 실행 순서만 출력한다. `--smoke`는 6,200건에서 A·B·D 각각 예열 1회와 검증 1회를 실행하며, 본 측정과 별도 디렉터리에 기록한다.
- 데이터는 규모마다 한 번 적재하고 실제 기본 조회 행 수를 검사한다. 같은 규모의 모든 방식과 라운드가 동일한 DB 행을 사용한다. 62일 범위, 고정 시드, MySQL 리소스 및 인덱스, JVM Heap 512MiB와 HikariCP 최대 5개를 유지한다.
- 본 측정은 A·B·D로 진행한다. C는 62,000건·Batch Size 500 예비 결과에서 비교 대상에서 제외됐으며 구현과 예비 자료는 보존한다. B Fetch Size와 D Batch Size는 500이다.
- 각 라운드에서 3개 방식을 차례로 실행한다. 아래 순서는 라운드마다 각 방식의 위치를 교차하며 전체 15개 라운드에서 각 방식이 첫째·둘째·셋째 위치에 각각 5번 등장한다.

| 데이터 행 수 | 1라운드 | 2라운드 | 3라운드 | 4라운드 | 5라운드 |
| ---: | --- | --- | --- | --- | --- | --- |
| 6,200 | A→B→D | B→D→A | D→A→B | D→B→A | B→A→D |
| 31,000 | A→D→B | A→B→D | B→D→A | D→A→B | D→B→A |
| 62,000 | B→A→D | A→D→B | A→B→D | B→D→A | D→A→B |

한 블록은 새 JVM 1회 기동(첫 기동 1회와 이후 재시작 44회), 워밍업 10회, 본 측정 1회다. 전체 **JVM 기동 45회, 워밍업 450회, 본 측정 45회**로 CSV 요청은 495회다. 시작 시각 사이 최소 간격은 5초이며 DB는 블록 사이에도 유지한다. 간격만 37분 30초이고 JVM 기동·종료, 데이터 적재, 최종 응답과 로그 저장을 포함하면 약 **45~50분**을 예상한다. 이미지나 의존성의 최초 다운로드 시간은 별도다.

### 카운터와 요청 간섭

- JVM의 Actuator Health UP, 시작 로그의 전략·크기·진단 비활성 상태, 실제 풀 최대 값을 확인한 뒤 k6를 실행한다. 헬스체크는 준비 단계에서만 호출한다. 진단 로그와 EXPLAIN은 측정 전에 종료한다.
- 로컬 재현에서는 Actuator 헬스체크 호출 시 HikariCP 반환 수가 증가했다. HTTP 요청을 멈춘 상태에서도 기동 약 60초 뒤 인계 만료 스케줄러가 SQL을 실행하며 반환 수가 1회 증가했다. 예비 실험 C의 3회차와 8회차에 겹친 작업을 특정할 기록은 없다. HikariCP 지표는 풀 전체 값이므로 당시 3회 반환을 CSV 요청 하나에 귀속할 수 없다.
- 본 측정 전용 런처 설정은 고정 간격 DB 정리 작업의 첫 실행을 기동 1시간 뒤로 미루고 알림 cron을 비활성화한다. 기존 수동 perf 실행 및 dev/prod 동작은 그대로 유지한다. 반환 수가 2회를 초과하면 값을 보정하지 않고 원시값과 초과 시도 수를 남긴다. Actuator 원시값은 요청을 사이에 두고 비교하고, 응답 flush 직후 HTTP 완료 카운터가 반영될 때까지 최대 1초 확인한다.
- HTTP 상태나 CSV 검증, 서버 완료 카운터 확인이 실패하면 다음 요청·블록을 중단한다. JVM PID는 러너가 관리하고 정상 종료·오류·Ctrl+C 또는 SIGTERM 시 정리한다. Compose는 다음 실행에서 재사용할 수 있도록 유지한다. 컨테이너를 종료하려면 위 종료 명령을 사용한다.

### 저장과 재개

실행 시작에 출력되는 `build/perf/runs/events-<시각>-<고유값>/`을 사용한다. 이 디렉터리는 고정 실행 계획, JAR 사본, 데이터 지문, 블록별 시도, 버전별 집계를 담는다.

| 경로 | 내용 |
| --- | --- |
| `run.json`, `dataset-*.json` | 실행 순서·조건·코드 지문, 물리 PK를 포함한 데이터 지문 |
| `blocks/<블록>/attempt-*/jvm.log`, `k6.log`, `k6-console.log` | 실행 및 요청 원본 |
| `blocks/<블록>/attempt-*/warmup.jsonl`, `measurement.jsonl` | 예열·본 측정 요청 및 Actuator 전후 스냅샷 |
| `blocks/<블록>/attempt-*/result.json`, `prometheus.json` | 완료 본 측정, JVM 시작 시각이 일치하는 Prometheus 관측 표본 |
| `reports/report-*/measurements.json`, `summary.csv`, `summary.md` | 완료본, 조건별 통계와 실패·정합성 결과 |

```sh
python3 perf/csv-benchmark.py --resume build/perf/runs/events-<시각>-<고유값>
```

재개는 완료 블록을 건너뛰고 미완료 블록을 새 JVM과 새 시도 디렉터리에서 예열부터 다시 시작한다. 재개 전 실험 데이터와 러너를 변경하지 않는다. 기존과 다른 데이터 지문 또는 코드 지문이 감지되면 중단한다. 실패·중단 시도와 이전 보고서는 보존한다.

추가 요청 없이 기존 원본을 다시 집계하려면 `python3 perf/csv-benchmark.py --summarize <실행 디렉터리>`를 실행한다. 결과는 Gradle 출력 경로에 있으므로 보존할 실행 디렉터리는 `gradlew clean` 전에 별도로 복사한다.

시간은 ms이며 완료 본 측정의 평균·중앙값·최솟값·최댓값·표본 표준편차를 저장한다. 예열은 집계에서 제외한다. HTTP 실패율과 CSV 정합성은 원본이 기록된 본 측정 시도 기준이며 재개 전 실패도 포함한다. 응답을 받기 전에 프로세스가 종료되어 표본을 남기지 못한 경우에는 attempt 로그에서 확인한다.

Heap과 프로세스 CPU는 요청 수명에 포함된 **1초 Prometheus 관측값**만 보고한다. JVM 시작 시각으로 다른 재시작의 표본을 제외하고, 요청 내 표본 수와 관측 최대값을 기록한다. 요청이 두 스크레이프 사이에서 끝나 표본이 없는 경우 최대값은 JSON `null`로 저장된다. 이 값은 요청 내 실제 피크나 CPU 사용 시간으로 해석할 수 없다. 요청별 시간과 GC·HikariCP 값은 Actuator 스냅샷 차이로 기록한다.

## 운영 CSV 내보내기의 사용자 API 영향 비교

이 실험은 기존 A 방식과 동기식 CSV 내보내기를 대상으로 한다. 기존 62,000 Events 데이터, CSV 관리자 계정, MySQL 볼륨, perf JVM·Docker·Prometheus 설정을 재사용한다. 다른 Events 시드가 적재되어 있으면 실행을 중단한다. Docker Desktop은 CPU 4코어·메모리 6GB로 설정하고 수동으로 실행한 perf JVM을 먼저 종료한다.

### 사용자 API와 데이터

| API | 호출 비율 | 선정 근거 |
| --- | ---: | --- |
| `GET /api/v1/today` | 40% | 홈의 오늘 할 일 조회. 활성 사용자와 소유 개체, 활성 루틴, 당일·최신 기록, 관리 항목과 종 정보를 조회한다. |
| `GET /api/v1/pets/{petId}` | 30% | 개체 상세 진입. 요청한 개체의 소유권과 종·성장 단계·모프 정보를 조회한다. |
| `GET /api/v1/pets` | 20% | 내 개체 전환과 탐색. 소유 개체와 목록에 필요한 종·성장 단계 및 모프 정보를 조회한다. |
| `GET /api/v1/records?size=20` | 10% | 기록 피드 첫 페이지. 활성 개체에 대한 소유자 범위, 기록 페이지, 관련 개체·관리 항목 및 사진 메타데이터를 조회한다. |

비율은 API 역할을 기준으로 정한 가정이다. 10 VU는 가상의 동시 사용자 10명이다. VU별로 전용 일반 계정 1개를 배정하고 1초마다 GET 1건을 예약한다. VU 시작을 100ms씩 분산하고 동일한 10요청 순환 패턴을 양쪽 조건에 적용한다. 이전 요청이 해당 슬롯을 1초 이상 지연시키면 밀린 슬롯을 건너뛰며 결과에 남긴다. 요청 중 타임아웃은 10초다.

전용 SQL은 로컬 `pabom_perf` 세션 확인과 fixture 잠금 아래 별도의 GENERAL/USER 계정 10개, 활성 개체 50마리, 일일 체중 루틴 50개, 과거 완료 기록 1,200건을 최초 한 번만 만든다. 계정별 개체 5마리와 체중 기록 120건을 사용한다. 사진이 없는 합성 데이터다. 동일한 fixture를 이후 실행에 재사용한다. 기존 Events와 Events 계정의 행은 조회만 한다. 각 실행의 fixture 지문과 JAR를 함께 보관한다.

k6는 기존 perf ACCESS 토큰 발급 헬퍼와 Bearer 인증을 쓴다. 매 블록 시작 전에 네 API의 정상 응답, 미인증 CSV 401, 일반 사용자 CSV 403, 타인 개체 404를 확인한다. 권한 확인의 기대 상태는 k6 HTTP 실패율에서 제외한다. 사용자 계정은 사용자 시나리오의 iteration 인덱스로 배정하고 시나리오 이름, 전역 VU ID, 계정 인덱스를 기록한다. 측정 중에는 계정별 슬롯과 API 순서, 응답 본문, 소유 개체와 기록 정렬 순서, 페이지 커서 및 오늘 할 일의 루틴을 검사한다. 관리자 CSV는 파일 메타데이터, UTF-8 BOM, 헤더, 전체 행 수, UID·시간 정렬 및 응답 바이트 SHA-256을 기록한다.

### 실행 계획

| 블록 | 실행 순서 | 워밍업 | 측정 | CSV |
| --- | --- | ---: | ---: | --- |
| 1라운드 | 기준군 → 실험군 | 각 30초 | 각 120초 | 실험군 4회 |
| 2라운드 | 실험군 → 기준군 | 각 30초 | 각 120초 | 실험군 4회 |
| 3라운드 | 기준군 → 실험군 | 각 30초 | 각 120초 | 실험군 4회 |

매 블록은 새 JVM으로 기동하며 사용자 요청으로만 워밍업한다. 첫 실험군 CSV는 측정 시작 20초 뒤에 실행한다. 이후 25초 이상 간격으로 45초·70초·95초에 순차 요청한다. 짧은 단일 다운로드에서 놓치기 쉬운 중첩 표본을 확보하면서 여러 운영자가 동시에 내려받는 부하는 제외한 실험 설계다. 간격은 실측 운영 빈도 대신 이 목적에 맞춰 정했다. A의 이전 다운로드 평균 약 454ms와 초당 약 10건을 기준으로, 12회 CSV 전체에서 각 조건의 중첩 표본을 약 54건 내외로 예상한다.

정상 스케줄 기준 사용자 요청은 측정 7,200건, 워밍업 1,800건이다. 여기에 블록당 사용자 API 정상 확인 4건과 권한 확인 3건, 실험군 전체 CSV 12건이 추가된다. 각 라운드에서 실험군 CSV의 실제 시작·종료 시간을 양쪽 측정 시작 시점에 맞춰 정렬한다. 전체, CSV 중첩, 시작 1초 이내에 종료한 요청, 종료 1초 이내에 시작한 요청을 별도로 집계한다. p95는 HTTP 200 표본이 100개 이상, p99는 500개 이상일 때 표시한다.

### 실행, 재개 및 결과 확인

```sh
python3 perf/user-impact.py --print-plan
python3 perf/user-impact.py --smoke
python3 perf/user-impact.py
python3 perf/user-impact.py --resume build/perf/runs/impact-<시각>-<고유값>
python3 perf/user-impact.py --summarize build/perf/runs/impact-<시각>-<고유값>
```

위의 `<시각>-<고유값>` 부분은 실행 시 출력된 실제 디렉터리 이름으로 교체한다. `Ctrl+C` 또는 SIGTERM으로 중단하면 k6와 해당 블록 JVM을 종료하고 로그를 남긴다. 동일 경로를 재개하면 완료한 블록을 건너뛰고 중단한 블록은 새 시도 디렉터리에서 다시 시작한다. 스크립트·JAR·데이터 지문이 최초 실행과 일치해야 한다. `--summarize`는 완료 블록에서 다시 집계하며 JVM을 시작하지 않는다. 스모크는 사용자 10 VU로 양쪽을 각 1블록 실행한다. 블록당 4초 워밍업·10초 측정을 수행하고 실험군에는 관리자 CSV VU 1개를 추가해 A 방식 다운로드 1회를 검증한다.

- 전체 실험의 스케줄은 15분이며 JVM 6회 기동과 종료, 빌드, 준비 및 저장을 포함해 **약 16~18분**을 예상한다.
- `build/perf/runs/impact-*/blocks/*/attempt-*/`의 원본 로그에서 사용자·CSV 요청 시작·종료 시각과 검증 상태, 1초 Prometheus 원시 표본과 MySQL Docker stats를 확인할 수 있다.
- 구조 검증 실패 시 `failure.json`에 사유를 기록하며 Prometheus와 MySQL 관측을 보존한다. 예정·전송·미전송·HTTP 실패·늦은 시작은 각각 집계한다. 늦은 시작은 예정 시각을 1ms 이상 넘긴 전송이다. 만료된 사용자 슬롯은 미전송으로 기록하며, 스모크에서 이 슬롯은 계정·API 순서 검증에 포함한다.
- `build/perf/runs/impact-*/reports/report-NNN/`에 `measurements.json`, `summary.csv`, `summary.md`가 생성된다. 스모크 경로의 접두사는 `impact-smoke-`다.
- Grafana의 HTTP 경로 선택기에서 사용자 API는 `/api/v1/pets`, `/api/v1/pets/{petId}`, `/api/v1/records`, `/api/v1/today`를, CSV는 `/api/v1/admin/exports/{type}`을 선택한다. Grafana 지연은 서버 측 처리 시간이며 다운로드와 TTFB의 클라이언트 지표는 결과 파일에 기록된다. 같은 대시보드에서 Hikari Active/Idle/Pending·획득/사용, Heap, CPU 및 GC를 확인한다. [Grafana PABOM CSV 성능 실험](http://127.0.0.1:13000/d/pabom-csv-perf)
- Prometheus 게이지는 전체 측정 구간에 관측된 값이다. 누락 시 비워 두며 CSV 단건의 순간 최대나 스크레이프 사이의 대기는 판별할 수 없다. Hikari 타이머는 일반 사용자·운영자 요청을 모두 포함한 풀 단위 집계다. 실패율·정합성·슬롯 누락과 라운드별 편차를 확인한 후 비교를 해석한다.
