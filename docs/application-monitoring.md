# PABOM 애플리케이션 모니터링 운영 가이드

관련 이슈 #96. Spring Boot 3.5.16, Micrometer 1.15.12, Grafana Alloy v1.22.1 기준이다.

## 포트와 접근 범위

| 프로파일 | 기존 API Health Check | Management |
| --- | --- | --- |
| dev | `http://127.0.0.1:8080/api/v1/health` | `127.0.0.1:9080` |
| prod | `http://127.0.0.1:8081/api/v1/health` | `127.0.0.1:9081` |
| local, test, ci | 기존 API 포트 | 기존 Actuator health·info 사용, Prometheus 비활성 |

dev·prod에서는 `/actuator/health`, `/actuator/info`, `/actuator/prometheus`가 별도의 management 서버에 등록된다. 상세 health 정보는 공개하지 않는다. API 포트에는 Actuator 매핑이 없으며, 공개 도메인은 기존 API 포트로 프록시한다. 개발 배포는 `/api/v1/health`의 HTTP 성공을 확인한다. 운영 배포는 내부·외부 HTTP 200과 `status=UP`을 확인한다.

`MANAGEMENT_SERVER_PORT` 변경 시 해당 프로세스의 API 포트 및 다른 서비스와 겹치지 않는 양의 포트를 지정하고 Alloy 대상도 갱신한다. 고정 주소가 설정된 상태에서 API와 같은 포트를 지정하면 Spring Boot가 시작 시 거부한다. 같은 EC2의 로컬 프로세스에는 loopback 접근 권한이 있으므로 여기서는 동일 호스트의 신뢰 경계를 사용한다. 호스트 내부 격리가 필요해지면 management 전용 인증과 Alloy 스크레이프 자격증명 관리가 별도로 필요하다. [Spring Boot HTTP 관리 포트](https://docs.spring.io/spring-boot/3.5/reference/actuator/monitoring.html)

## 메트릭과 시계열

| 영역 | Prometheus 메트릭 |
| --- | --- |
| 수집 상태 | `up` (Alloy 생성) |
| JVM 메모리 | `jvm_memory_used_bytes`, `jvm_memory_max_bytes` (`area="heap"`) |
| JVM GC | `jvm_gc_pause_seconds_count`, `jvm_gc_pause_seconds_sum` (해당 GC 알림 발생 뒤 등록), `jvm_gc_memory_allocated_bytes_total` |
| JVM 스레드 | `jvm_threads_live_threads` |
| 프로세스 | `process_cpu_usage`, `process_uptime_seconds`, `process_start_time_seconds` |
| 애플리케이션 | `application_started_time_seconds` (Boot 시작 소요 시간), `application_ready_time_seconds` (준비 완료 소요 시간) |
| HTTP | `http_server_requests_seconds_count`, `http_server_requests_seconds_sum`, `http_server_requests_seconds_bucket`. 기본 라벨 `method`, `status`, `uri`, `outcome`, 예외 클래스 라벨 |
| HikariCP | `hikaricp_connections_active`, `hikaricp_connections_idle`, `hikaricp_connections_pending`, `hikaricp_connections_max`, `hikaricp_connections_timeout_total` |

Spring MVC의 매핑 템플릿과 고정 fallback을 사용한다. 서로 다른 ID는 한 템플릿으로, 여러 미등록 경로는 공통 404 태그로 집계된다. 사용자·개체·기록 ID, 이메일, 닉네임, 토큰, 원본 URI, query/body, SQL, 예외 메시지는 메트릭 라벨에서 제외된다. Spring Boot의 기본 URI 태그 제한은 100개다. 현재 컨트롤러 매핑 선언은 66개이며 여러 HTTP 메서드가 경로를 공유한다. 신규 템플릿이 한도에 도달하면 추가 URI의 메트릭 등록이 거부되고 API 응답은 계속 처리된다. 라우트 증가 시 먼저 실제 URI 라벨 분포와 MeterFilter 경고를 확인한다.

`http.server.requests`에만 10, 25, 50, 100, 250, 500ms와 1, 2, 5, 10, 30s 경계를 지정한다. 짧은 API 지연과 수 초의 외부 의존성 지연을 같은 버킷으로 집계한다. `+Inf`를 포함해 HTTP 고유 태그 조합당 버킷 12개가 추가된다. 100개 조합이면 버킷 1,200개와 count/sum 200개를 Cloud로 보낸다. 100은 산정 예시이며 URI 한도와 HTTP 태그 조합 수는 별개다. p95는 버킷 내 근사치이며 p95가 최상위 열린 구간에 있으면 Prometheus는 마지막 유한 경계 30초를 반환한다. HTTP `_max`와 진행 중 요청 메트릭은 아래 Cloud 전송 대상에서 제외한다. [Spring Boot 메트릭](https://docs.spring.io/spring-boot/3.5/reference/actuator/metrics.html), [Micrometer 히스토그램](https://docs.micrometer.io/micrometer/reference/1.15/concepts/histogram-quantiles.html)

### 미완료 업로드

`pabom_upload_pending`은 복구 배치 종료 시점의 전체 미완료 건수다. `pabom_upload_oldest_seconds`는 같은 스냅샷에서 가장 오래된 작업의 현재 경과 시간이다. 초기값은 0이며 기본 5분 간격으로 갱신한다. 조회 실패 시 마지막 값이 유지된다. 각 인스턴스가 같은 DB를 읽으므로 최댓값으로 집계한다.

`pabom_upload_recovery_success_total`은 최종 작업 제거, `pabom_upload_recovery_failure_total`은 복구 시도 실패, `pabom_upload_recovery_retries_total`은 같은 단계의 재시도를 센다. 두 번째와 세 번째 확인 삭제는 각각 별도 단계다. `pabom_upload_recovery_duration_seconds_count`와 `_sum`은 선점 시도부터 결과 처리까지 측정하며 예약 대기 시간은 제외한다. ID나 객체 키를 태그에 넣지 않는다. UPLOAD_RECOVERY는 기존 구조화 실패 필터에 포함한다.

알림 후보는 가장 오래된 작업 90분 초과가 5분 지속되는 경우와 10분 내 실패 3회 이상이다. 기본 유예 2분, 재확인 10분, 마지막 확인 1시간과 배치 대기를 고려한 후보값이다. 배치 지연, S3 장애, 권한 오류를 함께 확인한다. 환경별 기준은 실제 관측 후 조정한다.

```promql
max(pabom_upload_pending{job="pabom-backend",environment="prod"})
max(pabom_upload_oldest_seconds{job="pabom-backend",environment="prod"}) > 5400
sum(increase(pabom_upload_recovery_failure_total{job="pabom-backend",environment="prod"}[10m])) >= 3
sum(rate(pabom_upload_recovery_duration_seconds_sum{job="pabom-backend",environment="prod"}[5m]))
/
sum(rate(pabom_upload_recovery_duration_seconds_count{job="pabom-backend",environment="prod"}[5m]))
```

복구 배치가 길어지면 미완료 건수는 이전 스냅샷에 머문다. 첫 배치가 끝나기 전에는 0일 수 있다. 오래된 작업의 경과 시간은 마지막 스냅샷 기준으로 계속 증가한다. 복구 성공은 세 번째 삭제 뒤 작업 제거를 집계하므로 첫 삭제가 진행 중이어도 성공률은 낮게 보일 수 있다. 스케줄러 지연이 의심되면 아래 처리량과 Hikari 대기, FILE_CLEANUP·UPLOAD_RECOVERY 실패를 함께 확인한다.

```promql
sum(increase(pabom_upload_recovery_success_total{job="pabom-backend",environment="prod"}[30m]))
sum(increase(pabom_upload_recovery_retries_total{job="pabom-backend",environment="prod"}[30m]))
```

정식 실험의 S12는 업로드 장애 아래 정상 조회를 비교했다. 추가 실험은 50건 복구 배치와 기존 파일 DELETE 재시도를 비교했다. 운영 규모의 장기 백로그는 미측정이다. 최종 삭제 뒤 도착한 PUT은 작업 행이 없어 이 지표로 감지할 수 없다. [정식 비교와 한계](../experiments/mysql-s3-consistency/FINDINGS.md)

## 구조화 이벤트

`pabom.monitoring` Logger는 한 줄 JSON을 표준 출력에 기록한다. 기존 콘솔 진단 메시지와 Stack Trace는 로컬 journal에 남으며, 여러 줄 진단의 후속 줄은 `| `로 시작한다. 큰 진단 줄도 분할하고 그 후속 줄에 같은 접두사를 붙인다. 요청 값에 줄바꿈이 들어와도 일반 콘솔 출력에서 별도의 구조화 이벤트를 만들 수 없다.

| 필드 | 값 |
| --- | --- |
| `schema`, `timestamp`, `level` | `pabom.monitoring.v1`, UTC ISO 8601, `INFO` 또는 `ERROR` |
| `event`, `area`, `operation` | 고정 열거값. 장애 위치 및 작업은 아래 표 참조 |
| `error_code`, `exception_class` | 해당되는 경우 기존 API 오류 코드와 예외 단순 클래스명 |
| `http_method`, `http_status`, `uri_template` | HTTP 이벤트에만 기록. 매핑을 확인할 수 없으면 `UNKNOWN` |

| 이벤트 | 기록 위치와 조건 |
| --- | --- |
| `HTTP_5XX` | 최종 API/Servlet 5xx를 요청당 한 번 기록. DB 연결·풀 예외 및 서비스 health의 DB DOWN은 `DB`. S3 SDK·업로드 오류는 `S3`. Kakao/Google `*_UNAVAILABLE` 502는 제공자별 영역으로 기록 |
| `UPSTREAM_FAILURE` | 기존 API가 4xx로 응답하는 공급자 실패. Kakao/Google의 HTTP 429와 인가 코드 교환의 공급자 401/403을 기존 코드와 함께 기록. S3 업로드 롤백 보상 실패와 Expo 재시도 불가 응답·비정상 배치 응답에도 사용 |
| `RETRIES_EXHAUSTED` | Expo HTTP 429, 5xx, I/O 장애가 마지막 시도까지 지속될 때 기록. 성공한 재시도와 중간 시도는 구조화 이벤트에서 제외 |
| `TASK_FAILURE` | 파일·개체·탈퇴 정리, 인계 만료, 알림 준비·전송·영수증 스케줄러. 실행 중 같은 이벤트·영역·작업 조합은 한 번 기록. 파일·개체·탈퇴의 기존 백그라운드 재시도는 계속되므로 해당 작업에는 종료된 재시도라는 의미를 부여하지 않음 |
| `APPLICATION_READY`, `SHUTDOWN_STARTED`, `STARTUP_FAILED` | 메인 컨텍스트의 준비 완료와 정상 종료 시작, 애플리케이션 시작 실패. 강제 종료와 초기 로깅 설정 이전의 실패는 `up`, 외부 health, 로컬 journal로 확인 |

정상 4xx·인증 실패·입력 오류·일반 비즈니스 예외와 Expo의 `DeviceNotRegistered`는 운영 장애 이벤트에서 제외한다. 제공자가 HTTP 400만 반환해 인가 코드 오류와 구분할 근거가 없는 경우도 기존 계약에 따라 처리한다. 같은 요청의 자바 예외와 Servlet 오류 디스패치는 하나의 HTTP 이벤트로 집계한다.

요청·응답 값, 원본 URI, 개인정보, 인증 정보, SQL, JDBC URL, S3 객체 키·URL, 예외 메시지와 Stack Trace는 구조화 이벤트에서 제외한다. Handover의 기존 로컬 로그 보호를 유지하며, 구조화 로그에도 매핑 템플릿만 사용한다. Alloy에서도 원본 journal 메시지를 Cloud로 보내는 경로를 두지 않는다.

실제 로컬 통합 테스트의 HTTP 이벤트와 같은 형태다.

```json
{"schema":"pabom.monitoring.v1","timestamp":"2026-12-18T07:15:18.610311Z","level":"ERROR","event":"HTTP_5XX","area":"HTTP","operation":"HTTP_REQUEST","error_code":"INTERNAL_SERVER_ERROR","exception_class":"IllegalStateException","http_method":"GET","http_status":500,"uri_template":"/api/v1/pets/{petId}/routines"}
```

## Alloy v1.22.1 연동 예시

기존 EC2 메트릭, `prometheus.remote_write.grafana_cloud` 및 Loki writer의 인증 환경변수를 그대로 사용한다. 아래 `loki.write.grafana_cloud`는 예시 이름이므로 실제 기존 receiver 이름을 사용한다. 기존 journal reader가 같은 서비스 로그를 보내고 있다면 기존 reader를 아래 경로로 전환하고 이중으로 읽는 설정을 정리한다. prod만 상시 수집하고 dev 9080은 점검 시 직접 조회한다. [Alloy scrape](https://grafana.com/docs/alloy/v1.22/reference/components/prometheus/prometheus.scrape/), [Alloy journal](https://grafana.com/docs/alloy/v1.22/reference/components/loki/loki.source.journal/), [Alloy 로그 처리](https://grafana.com/docs/alloy/v1.22/reference/components/loki/loki.process/)

```alloy
prometheus.scrape "pabom_prod" {
  targets = [{
    "__address__" = "127.0.0.1:9081",
    "instance"    = constants.hostname,
    "environment" = "prod",
  }]
  job_name        = "pabom-backend"
  metrics_path    = "/actuator/prometheus"
  scrape_interval = "30s"
  scrape_timeout  = "5s"
  forward_to      = [prometheus.relabel.pabom_prod.receiver]
}

prometheus.relabel "pabom_prod" {
  forward_to = [prometheus.remote_write.grafana_cloud.receiver]
  rule {
    source_labels = ["__name__"]
    regex         = "up|scrape_(duration_seconds|samples_scraped|samples_post_metric_relabeling)|jvm_memory_(used|max)_bytes|jvm_gc_(pause_seconds_(count|sum)|memory_allocated_bytes_total)|jvm_threads_live_threads|process_(cpu_usage|uptime_seconds|start_time_seconds)|application_(started|ready)_time_seconds|http_server_requests_seconds_(count|sum|bucket)|hikaricp_connections_(active|idle|pending|max|timeout_total)|pabom_upload_(pending|oldest_seconds|recovery_(success_total|failure_total|retries_total|duration_seconds_(count|sum)))"
    action        = "keep"
  }
}

loki.source.journal "pabom_prod" {
  matches        = "_SYSTEMD_UNIT=pabom-prod.service _TRANSPORT=stdout"
  max_age        = "1h"
  format_as_json = false
  labels         = { service = "pabom-backend", environment = "prod", instance = constants.hostname }
  forward_to     = [loki.process.pabom_prod_events.receiver, loki.process.pabom_jvm_oom.receiver]
}

loki.process "pabom_prod_events" {
  forward_to = [loki.write.grafana_cloud.receiver]

  stage.match {
    selector            = `{service="pabom-backend"} !~ "^[{]\"schema\":\"pabom[.]monitoring[.]v1\","`
    action              = "drop"
    drop_counter_reason = "pabom_non_event"
  }

  stage.drop {
    longer_than         = "2KB"
    drop_counter_reason = "pabom_oversize_event"
  }

  stage.json {
    drop_malformed = true
    expressions = {
      schema          = "schema",
      timestamp       = "timestamp",
      level           = "level",
      event           = "event",
      area            = "area",
      operation       = "operation",
      error_code      = "error_code",
      exception_class = "exception_class",
      http_method     = "http_method",
      http_status     = "http_status",
      uri_template    = "uri_template",
    }
  }

  stage.template {
    source = "safe_json"
    template = `
      {{- if and
        (eq (.schema | default "") "pabom.monitoring.v1")
        (regexMatch "^[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9:.]+Z$" (.timestamp | default ""))
        (regexMatch "^(INFO|ERROR)$" (.level | default ""))
        (regexMatch "^(APPLICATION_READY|SHUTDOWN_STARTED|STARTUP_FAILED|HTTP_5XX|UPSTREAM_FAILURE|TASK_FAILURE|RETRIES_EXHAUSTED)$" (.event | default ""))
        (regexMatch "^(APPLICATION|HTTP|DB|S3|KAKAO_OAUTH|GOOGLE_OAUTH|EXPO|SCHEDULER)$" (.area | default ""))
        (regexMatch "^(STARTUP|SHUTDOWN|HTTP_REQUEST|DB_HEALTH|EXPO_SEND|EXPO_RECEIPTS|FILE_CLEANUP|FILE_CLEANUP_RETRY|UPLOAD_ROLLBACK|UPLOAD_RECOVERY|PET_CLEANUP|WITHDRAWAL_CLEANUP|HANDOVER_EXPIRATION|CARE_REMINDER|CARE_REMINDER_PREPARATION)$" (.operation | default ""))
      -}}
        {{- $safe := dict "schema" .schema "timestamp" .timestamp "level" .level "event" .event "area" .area "operation" .operation -}}
        {{- if regexMatch "^[A-Z0-9_]{1,100}$" (.error_code | default "") -}}
          {{- $_ := set $safe "error_code" .error_code -}}
        {{- end -}}
        {{- if regexMatch "^[a-zA-Z0-9_$]{1,120}$" (.exception_class | default "") -}}
          {{- $_ := set $safe "exception_class" .exception_class -}}
        {{- end -}}
        {{- if regexMatch "^(GET|HEAD|POST|PUT|PATCH|DELETE|OPTIONS|CONNECT|TRACE|UNKNOWN)$" (.http_method | default "") -}}
          {{- $_ := set $safe "http_method" .http_method -}}
        {{- end -}}
        {{- if regexMatch "^[45][0-9]{2}$" (.http_status | default "") -}}
          {{- $_ := set $safe "http_status" (int .http_status) -}}
        {{- end -}}
        {{- if regexMatch "^(UNKNOWN|/[a-zA-Z0-9_./{}*-]{0,255})$" (.uri_template | default "") -}}
          {{- $_ := set $safe "uri_template" .uri_template -}}
        {{- end -}}
        {{- $safe | toJson -}}
      {{- end -}}`
  }

  stage.output {
    source = "safe_json"
  }

  // toJson sorts map keys. Drop the source line if rewriting did not happen.
  stage.match {
    selector            = `{service="pabom-backend"} !~ "^[{]\"area\":"`
    action              = "drop"
    drop_counter_reason = "pabom_unapproved_event"
  }

  stage.static_labels {
    values = { source = "structured" }
  }
}

// A JVM can print this fatal message before Java logging can run.
loki.process "pabom_jvm_oom" {
  forward_to = [loki.write.grafana_cloud.receiver]

  stage.match {
    selector            = `{service="pabom-backend"} !~ "^Terminating due to java[.]lang[.]OutOfMemoryError:"`
    action              = "drop"
    drop_counter_reason = "pabom_non_jvm_oom"
  }

  stage.template {
    source   = "safe_json"
    template = `{"event":"JVM_OOM","level":"ERROR","area":"APPLICATION"}`
  }

  stage.output {
    source = "safe_json"
  }

  stage.match {
    selector            = `{service="pabom-backend"} !~ "^[{]\"event\":\"JVM_OOM\","`
    action              = "drop"
    drop_counter_reason = "pabom_unapproved_jvm_oom"
  }

  stage.static_labels {
    values = { source = "jvm_fatal" }
  }
}
```

Loki stream 라벨은 서비스·환경·인스턴스·소스와 Alloy 기본 job만 둔다. URI, 오류 코드, 예외 클래스는 JSON 필드로 조회한다. 일반 ERROR/WARN을 이어서 수집해야 한다면 별도 processor에서 확인된 로컬 고정 메시지만 매칭하고 출력도 고정 JSON으로 치환한다. 일반 메시지 본문과 파싱 실패 원문은 전송 대상에서 제외한다. fallback은 `source="fallback"`을 붙여 아래 구조화 장애 룰에서 제외하고, 기존 알림에 같은 장애 조건이 있으면 신규 룰 활성화 전에 기존 조건을 제거한다.

Grafana Cloud Free의 Loki 보관은 14일이며, 서비스 수집 목표는 월 5GB 이하(30일 평균 약 167MB/일)다. 첫날 Cloud Usage에서 ingest와 Prometheus 활성 시계열을 확인하고 7일 평균을 월 기준으로 환산한다. 초과 시 정상 INFO 확대에 앞서 실패 폭증 원인을 확인하고 불필요한 fallback을 제거한다. [Grafana Cloud Free 요금과 보관](https://grafana.com/pricing/)

## Grafana 조회

아래 앱 메트릭 필터는 `job="pabom-backend", environment="prod"` 기준이다. Heap 비율은 최대 용량이 양수인 풀만 분모에 넣는다. G1에서는 일부 풀의 max가 `-1`이다.

```promql
up{job="pabom-backend",environment="prod"}

100 * sum by (instance) (jvm_memory_used_bytes{job="pabom-backend",environment="prod",area="heap"})
    / sum by (instance) (jvm_memory_max_bytes{job="pabom-backend",environment="prod",area="heap"} > 0)

sum by (method, status) (rate(http_server_requests_seconds_count{job="pabom-backend",environment="prod"}[5m]))

100 * (sum(rate(http_server_requests_seconds_count{job="pabom-backend",environment="prod",status=~"5.."}[5m])) or vector(0))
    / sum(rate(http_server_requests_seconds_count{job="pabom-backend",environment="prod"}[5m]))

histogram_quantile(0.95, sum by (le) (
  rate(http_server_requests_seconds_bucket{job="pabom-backend",environment="prod"}[5m])
))

hikaricp_connections_active{job="pabom-backend",environment="prod"}
hikaricp_connections_max{job="pabom-backend",environment="prod"}
hikaricp_connections_pending{job="pabom-backend",environment="prod"}
```

요청이 없는 구간의 오류율·백분위는 Grafana에서 값 없음으로 표시한다. 지연 패널 단위는 초다. GC 시간은 `rate(jvm_gc_pause_seconds_sum[5m])`으로, GC 횟수는 `increase(jvm_gc_pause_seconds_count[5m])`로 확인한다.

```logql
{service="pabom-backend",environment="prod",source="structured"} | json | __error__="" | level="ERROR"

{service="pabom-backend",environment="prod",source="structured"} | json | __error__="" | event="HTTP_5XX" | uri_template="/api/v1/pets/{petId}/routines"

{service="pabom-backend",environment="prod",source="structured"} | json | __error__="" | event=~"APPLICATION_READY|SHUTDOWN_STARTED|STARTUP_FAILED"

sum by (area) (count_over_time(
  {service="pabom-backend",environment="prod",source="structured"}
  | json area="area", level="level" | __error__="" | level="ERROR" [10m]
))
```

## 장애·복구 알림

Grafana-managed 규칙의 평가 주기는 1분부터 시작한다. 아래 수치는 초기값이다. 기존 노드 메트릭의 실제 EC2 `job`·`instance`와 Synthetic Monitoring의 check 라벨을 Explore에서 확인해 아래 식에 넣는다. 외부 HTTPS check는 EC2 외부에서 `https://api.pabom.app/api/v1/health`에 30초마다 요청하고 HTTP 200 및 응답 `status=UP`을 확인한다. `probe_success`는 해당 별도 체크가 생성한다. [Synthetic Monitoring 검증](https://grafana.com/docs/grafana-cloud/observe-and-act/testing/synthetic-monitoring/analyze-results/troubleshoot-checks/), [Grafana No Data 및 Error](https://grafana.com/docs/grafana/latest/alerting/fundamentals/alert-rule-evaluation/nodata-and-error-states/)

| 장애 | 조회 쿼리 또는 아래 식 | 초기 임계치·지속 시간 | No Data 처리 |
| --- | --- | --- | --- |
| 앱 수집 실패·미수신 | **A** | 값 > 0.5, 1분. scrape 실패 약 2분, 샘플 미수신 3분을 식에서 판정 | 식에서 미수신 처리. 데이터소스 오류는 별도 경로 |
| 외부 Health Check | `min(max_over_time(probe_success{job="pabom-prod-external-health"}[2m]))` | 값 < 1, 1분. 선택한 probe 중 하나라도 2분간 실패 | Alerting. Check 미수신도 확인 |
| EC2 CPU | `100 * (1 - avg by (instance) (rate(node_cpu_seconds_total{mode="idle"}[5m])))` | > 80%, 10분 | Keep Last State. 기존 EC2 수집 알림으로 조사 |
| EC2 메모리 | `100 * (1 - node_memory_MemAvailable_bytes / node_memory_MemTotal_bytes)` | > 85%, 5분 | Keep Last State |
| EC2 디스크 | `100 * (1 - node_filesystem_avail_bytes{mountpoint="/"} / node_filesystem_size_bytes{mountpoint="/"})` | > 85%, 10분. 데이터 마운트가 별도면 해당 mountpoint도 확인 | Keep Last State |
| 커널 OOM | `increase(node_vmstat_oom_kill[5m])` | > 0, 즉시. 프로세스 종료 여부는 로컬 journal에서 확인 | Keep Last State |
| JVM OOM | `sum(count_over_time({service="pabom-backend",environment="prod",source="jvm_fatal"}[5m])) or vector(0)` | > 0, 즉시. JVM 종료 메시지를 고정 이벤트로 변환한 결과 | Normal. 애플리케이션 미수신은 **A** |
| HTTP 5xx 증가 | **B** | > 5%, 5분. 식에서 5분당 최소 20건과 5xx 3건 적용 | Normal. 수집 실패는 **A** |
| DB 풀 고갈 | **C** | > 0.5, 2분. 대기와 활성 90% 이상 동시 발생 또는 연결 timeout 1회 | Normal. 수집 실패는 **A** |
| DB·S3·OAuth·Expo·비동기 | **D** | > 0, 즉시. 최근 10분 오류에 대해 영역별 한 인스턴스 | Normal. 오류가 없는 로그 구간은 정상 |

**A · 수집 실패와 미수신**

```promql
(1 - max(max_over_time(up{job="pabom-backend",environment="prod"}[2m])))
or on() absent_over_time(up{job="pabom-backend",environment="prod"}[3m])
or on() vector(0)
```

단일 운영 대상 기준이다. 운영 노드를 늘리면 개별 인스턴스별 실패 및 기대 대상 목록으로 미수신을 판정한다.

**B · HTTP 5xx**

```promql
(
  100 * sum(increase(http_server_requests_seconds_count{job="pabom-backend",environment="prod",uri!="/api/v1/health",status=~"5.."}[5m]))
    / sum(increase(http_server_requests_seconds_count{job="pabom-backend",environment="prod",uri!="/api/v1/health"}[5m]))
)
and (sum(increase(http_server_requests_seconds_count{job="pabom-backend",environment="prod",uri!="/api/v1/health",status=~"5.."}[5m])) >= 3)
and (sum(increase(http_server_requests_seconds_count{job="pabom-backend",environment="prod",uri!="/api/v1/health"}[5m])) >= 20)
or vector(0)
```

**C · HikariCP 고갈**

```promql
clamp_max(
  (hikaricp_connections_pending{job="pabom-backend",environment="prod"} > bool 0)
  *
  ((hikaricp_connections_active{job="pabom-backend",environment="prod"}
    / hikaricp_connections_max{job="pabom-backend",environment="prod"}) >= bool 0.9)
  + (increase(hikaricp_connections_timeout_total{job="pabom-backend",environment="prod"}[5m]) > bool 0),
  1
)
```

**D · 구조화 장애 로그**

```logql
sum by (area) (count_over_time(
  {service="pabom-backend",environment="prod",source="structured"}
  | json area="area", level="level"
  | __error__=""
  | level="ERROR"
  | area=~"DB|S3|KAKAO_OAUTH|GOOGLE_OAUTH|EXPO|SCHEDULER"
  [10m]
))
```

1. Discord에서 대상 운영 채널의 웹훅을 만들고 Grafana Alerting의 Discord Contact point에 저장한다. 웹훅 URL은 Git과 로그에서 제외한다. Contact point의 시험 알림을 사용하고 **Disable resolved message**는 해제 상태를 유지한다. [Discord Contact point](https://grafana.com/docs/grafana/latest/alerting/configure-notifications/manage-contact-points/integrations/configure-discord/), [복구 메시지 설정](https://grafana.com/docs/grafana/latest/alerting/configure-notifications/manage-contact-points/)
2. 규칙에 `environment=prod`, `service=pabom-backend`를 부여한다. Discord 정책은 두 라벨로 그룹화하고 초기 대기 30초, 그룹 갱신 5분, 반복 4시간으로 시작한다. `DatasourceError` 및 명시적인 No Data 경로는 데이터소스 감시 정책으로 라우팅한다. 알림 본문은 규칙 이름, 임계치, 영역, 대시보드 링크만 사용한다.
3. 5xx 룰에서는 health를 제외하고 외부 health 룰에서 별도로 다룬다. 로그 알림은 구조화 소스만 조회하고 일반 HTTP 영역 오류는 5xx 메트릭 룰로 집계한다. 같은 의존성 장애로 외부 health와 로그 룰이 함께 발화할 수 있으므로 정책에서 한 알림 그룹으로 묶는다. 의존성 로그 복구는 10분 창에 새 이벤트가 없을 때, 외부 health 복구는 probe가 성공할 때 확인한다. 쿼리에서 단일 장애의 복구 시점은 관측 창만큼 늦어질 수 있다.
4. `node_vmstat_oom_kill`은 커널 OOM을 나타낸다. JVM OOM 룰은 `-XX:+ExitOnOutOfMemoryError`가 활성화되어 JVM이 정해진 종료 메시지를 출력한 경우에 적용된다. 운영 JVM 옵션을 확인하고, 그 외 강제 종료는 `up`과 `changes(process_start_time_seconds{job="pabom-backend",environment="prod"}[10m])`, 로컬 journal로 추적한다.

## 배포 후 확인과 복구

배포 전에 EC2에서 기본 포트가 비어 있는지 확인한다. 이전 버전이 이미 management를 사용 중이라면 해당 서비스 PID인지 확인한다. 기존 배포 경로로 교체한 뒤에는 두 management 포트가 각각 `127.0.0.1`에만 LISTEN해야 한다.

```bash
sudo ss -ltnp '( sport = :9080 or sport = :9081 )'

# EC2 내부에서 dev 확인
curl -fsS http://127.0.0.1:9080/actuator/prometheus | sed -n '1,10p'
curl -fsS http://127.0.0.1:8080/api/v1/health
curl -sS -o /dev/null -w '%{http_code}\n' http://127.0.0.1:8080/actuator/prometheus

# EC2 내부에서 prod 확인
curl -fsS http://127.0.0.1:9081/actuator/prometheus | sed -n '1,10p'
curl -fsS http://127.0.0.1:8081/api/v1/health
curl -sS -o /dev/null -w '%{http_code}\n' http://127.0.0.1:8081/actuator/prometheus
curl -sS -o /dev/null -w '%{http_code}\n' http://127.0.0.1:9081/actuator/env

# EC2 외부에서 접근 제한과 기존 Health Check 확인
for host in dev.api.pabom.app api.pabom.app; do
  curl -sS -o /dev/null -w '%{http_code}\n' "https://${host}/actuator/prometheus"
  curl -fsS "https://${host}/api/v1/health"
done
```

내부 scrape는 200과 Prometheus 텍스트, 두 API Health Check는 200과 `{"status":"UP"}`, API 포트의 scrape와 management `/actuator/env`는 404가 예상된다. 외부 scrape도 현재 프록시 기준 404가 예상된다. 외부에서 200이나 메트릭 본문이 보이면 Alloy 연결을 진행하기 전에 공개 라우팅을 점검한다.

Alloy 변경을 적용하는 운영 작업에서는 아래 순서로 확인한다.

1. 먼저 현재 Alloy 설정을 백업하고 스테이징 파일에 예시를 반영한다. prod 서비스 로그에서 기존 원문 또는 광범위 ERROR/WARN 경로가 Cloud로 남지 않는지 확인한다. 실제 설정 파일 경로는 서비스의 `ExecStart` 기준으로 확인한다. [Alloy validate 명령](https://grafana.com/docs/alloy/v1.22/reference/cli/validate/)
2. `alloy --version`, `alloy validate /path/to/config.staged.alloy`로 버전과 전체 설정을 확인한다. 승인된 작업 창에서 검증한 설정으로 교체하고 기존 Alloy 서비스 방식으로 reload한다. 이후 `systemctl is-active alloy`, `journalctl -u alloy --since "10 min ago" --no-pager`에서 구성·전송 오류를 확인한다.
3. 로컬 `journalctl -u pabom-prod.service -o cat --since "10 min ago" --no-pager | rg '^\{"schema":"pabom[.]monitoring[.]v1"'`에서 정상 시작 이벤트를 확인한다. Grafana Explore에서 두세 번의 scrape 주기 후 `up=1`, Hikari 연결 수, 실제 요청 후 HTTP 요청 건수와 버킷, Loki의 구조화 이벤트를 확인한다. dev stream과 원본 로그가 없는지도 점검한다.
4. 테스트용 알림 규칙 또는 Contact point의 시험 기능으로 Discord 발화·복구를 확인한다. 운영 트래픽이나 운영 DB에 장애를 주입할 필요는 없다. 롤아웃 구간에는 기존 EC2 메트릭 지속 수신, 메모리·CPU 추이, 로그 및 시계열 사용량도 같이 확인한다.
5. 문제가 있으면 신규 app scrape와 journal processor만 비활성화하거나 사전 백업에서 EC2 수집 설정을 복원한 후 `alloy validate`와 reload를 반복한다. 백업에 원문 전송 경로가 있으면 그 경로는 제외한다. Grafana 신규 룰을 일시 중지하고 기존 API health 및 EC2 수집을 다시 확인한다. 앱 롤백이 필요하면 기존 릴리스 롤백 경로를 사용한다.
