# MySQL–S3 장애 실험

저장소 루트에서 실행한다. Java 21 JDK, Python 3.10 이상, Bash, Git, 로컬 Docker Engine 또는 Docker Desktop과 Compose v2의 `up --wait`, Gradle 의존성 캐시 또는 다운로드 연결이 필요하다. Mac Apple Silicon과 Linux에서 기본 아키텍처를 사용한다. Docker Desktop을 먼저 시작한다.

```bash
cd experiments/mysql-s3-consistency
./setup.sh
./run-all.sh --smoke
./run-all.sh --repeat 3 --concurrency 8
./run-all.sh --scenario S03
./collect-results.sh
./cleanup.sh
```

각 실행 스크립트가 setup을 호출한다. Smoke는 S02·S03·S06·S11·S12를 한 번씩 실행한다. 전체는 A/B/C/D 공통 S01–S12와 LOAD, D 추가 S13–S18을 반복한다. 정식 명령은 174개 조합을 실행한다. D만 실행하려면 `./launch.sh production --repeat 1 --concurrency 8`을 사용한다. 단일 방식 또는 부하만 실행할 수 있다.

```bash
./run-baseline.sh --scenario S06
./run-comparison.sh --scenario S02
./run-load-test.sh --repeat 5 --concurrency 12
```

반복 1–100, 동시 업로드 1–32를 지원한다. 한 작업 디렉터리에서 한 번에 하나씩 실행한다. `./collect-results.sh <run-id>`로 특정 실행을 재집계한다. 실행 중 콘솔의 FAIL은 관측된 정합성 또는 가용성 실패다. ERROR는 주입·실행 오류이며 종료 코드 1과 로그를 남긴다.

## 격리와 실행

setup은 로컬 Unix 소켓, Java, Compose 설정과 서비스 health check를 확인한다. 무작위 Compose 프로젝트 ID를 .state에 기록한다. MySQL 8.4는 tmpfs, LocalStack 4.6.0은 S3 전용이며 둘 다 동적 루프백 포트를 사용한다. 외부 AWS 접속 없이 고정된 시험 자격증명과 로컬 엔드포인트를 사용한다. JVM은 별도 환경과 설정을 사용하며 기존 애플리케이션 설정을 읽지 않는다. cleanup은 해당 프로젝트의 컨테이너·네트워크·볼륨만 제거한다. 결과는 보존한다.

setup은 Git에서 99b8e38의 main 소스와 Gradle 설정을 임시 디렉터리에 추출해 A/B/C용 .legacy를 빌드한다. D는 현재 작업 트리의 .app을 사용한다. 같은 Lab.java를 컴파일하고 JVM마다 클래스패스와 DB 스키마를 분리한다. 기존 pabom_lab과 개선용 pabom_lab_d는 같은 전용 MySQL 컨테이너 안에 있다. 각 방식은 Flyway를 실행한다. Lab.java는 Spring Boot, Flyway, JPA, 실제 FileUploadService, FileCleanupService, FileCleanupScheduler, PhotoUsageService, SharedPhotoService, S3FileStorageAdapter를 선택적으로 로드한다. 실험 HTTP API는 인증·컨트롤러·multipart 비용을 제외한 서비스 호출을 측정한다. 실험 전용 데이터만 사용한다. 초기화는 전용 버킷의 전체 객체와 실험 DB의 사용자·파일·개체·공유·작업 데이터를 지운다.

방식마다 1회 업로드로 예열하고 매 시나리오를 새 사용자 두 명과 첨부된 보호 사진 한 장으로 시작한다. 각 JVM은 2 CPU 기준, 최대 힙 512MiB, Hikari 4개, 연결 대기 2.5초, Tomcat 최대 48개 스레드다. 요청 제한 22초, JVM 시작 90초, 시나리오 제한 150초다. PUT은 최대 2회, 전체 5초·시도 2초다. DELETE는 전체 15초·시도 5초이며 A/B/C는 최대 2회, D는 최대 4회로 고정한다. 스케줄러를 직접 호출하고 재시도 지연을 100ms로 줄인다. 운영 주기와 기본 SDK 제한은 FINDINGS.md에 기록했다.

## 방식과 장애

- D는 실제 FileUploadService와 FileCleanupScheduler.recoverUploads를 사용한다. 사전 기록된 키를 보상 삭제하고 실패 요청의 파일은 공개하지 않는다. 원본 저장이나 PUT 재생은 없다. 실험용 gate로 복구를 차단하지 않는다. D는 PUT 시 트랜잭션이 활성화돼 있으면 즉시 실패한다.
- D에서만 실험 Clock을 앞으로 이동해 최초 120초 유예, 600초 확인 삭제 및 3600초 최종 삭제를 실행한다. 재시도 지연은 공통으로 100ms다. 복구 시간은 실제 실험 경과 시간이며 가상 대기와 운영 스케줄 주기를 제외한다. S11은 실제 2.2초 대기 후 PUT이 정지된 상태에서 복구를 호출한다. S17은 의도적으로 유예를 넘긴다.


- A는 원본 업로드·보상·정리 경로다.
- B는 고정 1×1 PNG만 다룬다. 사용자와 한도를 검증하고 키·내용을 PENDING으로 커밋한 뒤 트랜잭션 밖에서 PUT한다. 파일 저장 시 사용자와 한도를 재검증하고 DONE과 파일 ID를 함께 커밋한다. 명시적 롤백은 CANCEL과 보상 삭제로 처리한다. 응답 유실·강제 종료 후에는 같은 키로 재생한다. 성공한 작업의 재실행은 기존 ID를 반환한다. 복구는 실험 제어기가 호출한다. 재시도 상한, 작업 보관 기한, 대용량 페이로드와 외부 요청 멱등키는 별도 설계 대상이다.
- C는 A에 ListObjectsV2 2개 단위 페이지 탐색을 추가한다. files/ 범위, 2초 유예, 물리 키와 미완료 작업 재검증 후 삭제한다. 단일 JVM의 읽기·쓰기 잠금으로 업로드와 정리를 배타적으로 제어한다. 업로드 중에는 스캔을 건너뛰고 이후 다시 실행한다. 여러 JVM이 공유하는 잠금은 없다.

| ID | 주입과 판정 |
|---|---|
| S01·02 | 파일 저장 뒤 URL 발급에서 예외를 던져 실제 DB 롤백을 유도한다. S02는 보상 DELETE까지 실패시킨다. |
| S03 | PUT 성공 직후 Runtime.halt(73)로 JVM을 종료하고 새 JVM에서 DB·S3를 조사한다. |
| S04·05 | DELETED 커밋 후 DELETE 직전 또는 성공 직후 예외를 던진다. DB 상태와 객체 유무를 확인하고 재시도한다. |
| S06 | HTTP 중계기가 성공한 PUT 응답을 6초 지연해 SDK timeout을 유도한다. 중계기에서 성공을 확인한다. |
| S07 | S04 실패 상태에서 JVM을 재시작하고 스케줄러를 호출한다. |
| S08 | 사용자·파일 잠금 상태로 첨부 커밋을 지연하고 삭제 후보 등록과 경합시킨다. |
| S09 | 실제 공유 서비스로 다른 사용자 파일 행을 만들고 원본과 마지막 참조를 순차 삭제한다. 인계 카드 API 전체는 기존 통합 테스트 범위다. |
| S10 | 같은 파일의 삭제를 동시에 요청하고 B는 완료된 작업을 중복 재생한다. |
| S11 | PUT 후 DB 반영 전 멈추고 유예 기간 경과 뒤 복구를 시도한다. |
| S12·LOAD | 동시 업로드와 정상 사진 사용량 조회 4건을 실행한다. S12는 1초 지연 후 HTTP 503을 반환한다. LOAD는 정상 대조군이다. |
| S13 | 키 예약 커밋 직후 PUT 진입 시 JVM을 종료한다. 객체 없이 남은 작업을 복구한다. |
| S14 | 파일 커밋 후 응답 전 JVM을 종료한다. TEMP와 객체를 보존한다. |
| S15 | 응답 유실 후 복구 DELETE를 실패시키고 재시작한다. 복구 두 건을 동시에 호출하고 다시 실행한다. |
| S16 | 중계기에서 PUT 전달을 보류하고 첫 삭제 뒤 전달한다. 지연 객체를 확인하고 두 번째 삭제를 검증한다. |
| S17 | PUT 후 일시 정지 중 유예를 넘겨 복구를 선점한다. 늦은 결과 반영은 실패하고 파일은 공개되지 않아야 한다. |
| S18 | 두 번째 삭제 이후 지연 PUT을 전달한다. 세 번째 삭제와 공유 사진 보호를 확인한다. |

S01·02·04·05·07은 실험 어댑터 예외, S03은 프로세스 종료, S06·12는 실제 HTTP 통신을 이용한다. S06은 LocalStack의 성공 응답을 지연시키므로 실제 AWS의 네트워크 단절이나 TLS 동작과 차이가 있다. IAM, 버전 관리, 삭제 마커, 수명 주기, 실제 요금과 AWS 지연 분포는 검증 범위 밖이다.

## 추가 검증

```bash
./launch.sh production --scenario S18 --repeat 1
./launch.sh production --scenario S18 --repeat 1 --after-final
./launch.sh probes
./launch.sh probes --only schedule
```

S18은 공유 사진의 원본 행을 먼저 제거하고 수신자 파일과 첨부 사진을 보호한다. 실패한 PUT을 두 번째 DELETE 완료 후 전달해 객체가 다시 생성됐는지 확인한다. 기준 커밋에서는 이 시점에 작업 행이 사라졌다. 현재는 세 번째 DELETE가 객체를 제거한다. `--after-final`은 작업 행 삭제까지 기다리는 음성 대조군으로 고아 1건과 FAIL이 예상된다. 정식 반복에 포함하지 않는다.

`probes`는 독립 결과 디렉터리에 query-2.json, schedule-2.json, retry-2.json, retry-4.json 및 probe.log를 기록한다. `--only query`, `--only schedule`, `--only retry`로 선택할 수 있다. 실험용 MySQL과 LocalStack을 사용하며 기존 시나리오처럼 전용 데이터를 초기화한다. 시나리오 집계기는 probes에 적용하지 않는다.

## 결과 읽기

정식 3회 결과는 `results/20261229-144830-0f28b1b9/`에 있다. [FINDINGS.md](FINDINGS.md)는 1회 비교와 정식 결과를 구분한다. [IMPLEMENTATION.md](IMPLEMENTATION.md)는 운영 적용과 후속 검토를 기록한다. S16의 지연 PUT은 두 DELETE 사이에만 전달한다. 이전 171건은 공통 SDK 최대 2회였으며 이후 D의 DELETE는 4회로 분리했다.

`results/<run-id>/metadata.json`은 실행 조건, `baseline/` 및 `candidates/`의 JSON은 원본 스냅샷과 요청·메트릭·S3 호출, `logs/`는 JVM 로그다. comparison.csv와 summary.md는 집계다. 메트릭 샘플은 원본 JSON의 samples에 포함한다. 식별자는 메트릭 라벨에 넣지 않는다.

- 초기 고아는 장애 관측 시점의 객체 키에서 모든 파일의 물리 키를 뺀 집합이다. 최종 고아는 복구 후 같은 계산이다. DELETED 외 파일의 누락, 보호 사진 손실, 미완료 작업, 예상 수량 초과, 정상 조회 실패를 검사한다. 중복 수는 예상 최종 객체 수를 초과한 개수다. B의 재생 성공은 TEMP 한 건, A·C·D의 실패 업로드는 객체 제거가 목표다. D의 S14는 커밋된 TEMP 한 건을 유지한다.
- 복구율은 S01–S07의 통과 실행 수를 전체 실행 수로 나눈다. 실패 작업 수는 실패 업로드 요청과 실패한 삭제 작업의 합이다. 복구 성공 작업 수는 통과한 실행의 실패 작업 수다. S12의 정상 조회 실패는 별도 read_errors로 집계한다.
- 복구 시간은 장애 관측부터 최종 상태 확인까지다. S03은 종료 코드 확인, S07은 실패 상태 확인 전부터 재시작을 포함한다. completion_ms는 시나리오 시작부터 최종 검증까지다. 미복구는 복구 시간 N/A다.
- HTTP 백분위는 nearest-rank 방식이며 실패 응답도 포함한다. http_s는 측정한 요청 수를 최초 요청 시작부터 마지막 응답까지의 초로 나눈다. tx_ms와 connection_ms는 Micrometer 타이머 합계 증가분을 횟수 증가분으로 나눈 값이다. 재시작 구간은 N/A다. CPU는 JVM 프로세스 사용률, 메모리는 JVM 사용량, Pending과 스레드는 약 50ms 간격 표본의 최댓값이다. 계측과 상태 검증도 DB 및 LIST 비용에 포함된다.
- PUT·GET·DELETE는 중계기 관측 횟수다. GET은 검증용 LIST를 포함한다. repeated_puts는 동일 키 재호출로 SDK와 작업 재실행을 포함한다. recovery_passes는 명시적으로 요청한 복구 횟수다. 예상 비용은 리전별 PUT/LIST 단가에 해당 호출 수를 곱해 산정한다. 실제 청구액은 측정하지 않는다.

전달할 파일은 `results/<run-id>/metadata.json`, `results/<run-id>/comparison.csv`, `results/<run-id>/summary.md`다. ERROR가 있는 경우 해당 방식의 `logs/A.log`, `logs/B.log`, `logs/C.log` 또는 `logs/D.log`와 해당 JSON을 함께 전달한다. 단일 표본으로 성능을 확정하지 않는다.


## D 비교 지표

- metadata.json은 기준선 커밋, D의 소스 해시, 작업 트리 변경 여부, 실제 MySQL 버전과 실험 설정을 기록한다. 원본 117개 결과와 새 결과는 별도 실행 ID에 저장한다.
- upload_successes는 HTTP 200 업로드 건수다. S03·13·14는 응답이 없으므로 성공 요청으로 집계하지 않는다. failed_jobs와 recovered_jobs는 기존 시나리오 판정에 따른 집계다. S12의 복구 성공은 정상 조회와 기대 상태를 포함하며 실패한 PUT의 성공을 뜻하지 않는다.
- pool_timeouts는 Hikari 카운터 증가분이다. read_p50·p95·p99와 upload_p50·p95·p99는 각 방식과 시나리오의 요청을 합쳐 계산한다. 재시작 구간의 JVM 타이머와 카운터는 N/A다. 표본 사이의 짧은 활성 연결은 관측에서 빠질 수 있다.
- sdk_retries는 중계기의 amz-sdk-request 시도 번호가 2 이상인 요청 수다. 헤더 수집이 불완전하면 N/A다. repeated_puts는 같은 키의 추가 호출 전체를 포함한다. recovery_retries는 D에서 같은 복구 단계에 재진입한 횟수다.
- innodb_rows_inserted·updated·deleted는 전용 인스턴스의 SHOW GLOBAL STATUS 증가분이다. 사용자 생성, 실험 작업, 복구, 롤백 전 변경도 포함할 수 있다. 같은 시나리오의 차이를 비교하며 커밋된 업무 행이나 SQL 문 수로 해석하지 않는다.
