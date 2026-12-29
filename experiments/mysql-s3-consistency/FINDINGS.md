# 기존 경로 검토

경로 기준은 src/main/java/com/pabom/backend/다. 문서 기준은 docs/ 아래 네 정책 문서다.

- file/application/service/FileUploadService.java:45–75,155–185는 사용자 잠금과 용량 확인, 이미지 검사, PUT, 롤백 콜백 등록, TEMP 저장, URL 발급 순이다. PUT 응답 유실 또는 등록 전 강제 종료 시 콜백이 없다. 등록 후 롤백도 삭제 실패를 OperationalEvents에 기록하고 원래 예외를 유지한다. file-lifecycle.md:21의 DB 미기록 가설과 일치한다.
- file/application/service/PhotoUsageService.java:44–80, user/infrastructure/persistence/UserJpaRepository.java:24–25, file/infrastructure/persistence/FileJpaRepository.java:64–102는 사용자 다음 파일 쓰기 잠금, 소유자·용도·만료·삭제 후보·중복 첨부 검증을 사용한다. pet/application/service/PetCommandService.java:183, record/application/service/RecordService.java:157,177, handover/application/HandoverLifecycle.java:32–36은 참조 변경과 후보 등록을 같은 트랜잭션에 둔다. photo-album-policy.md:40–50의 보존 및 시계 조건을 확인했다.
- file/application/service/FileCleanupService.java:45–68,95–154는 DB 후보만 조회한다. READ_COMMITTED 신규 트랜잭션에서 사용자·파일 잠금, 참조 재검증과 만료 기록 FK 해제, DELETED 커밋 후 별도 트랜잭션에서 재검증 및 S3 삭제, DB flush를 실행한다. S3 성공 후 DB 롤백도 같은 키로 재시도한다. file/infrastructure/scheduling/FileCleanupScheduler.java:15–20은 기본 300초 간격, 배치 50, 실패 지연 300초다. 재시도 횟수 상한은 없다. 참조가 유지되면 후보가 남아도 물리 삭제가 보류된다.
- handover/application/HandoverService.java:158,239–246과 file/application/service/SharedPhotoService.java:28–40은 수신자용 새 파일 ID와 동일한 물리 키를 연결한다. S3 복사는 없다. file/domain/entity/File.java:42–46,175–176의 물리 키 우선 규칙과 file/infrastructure/persistence/SharedPhotoObjectRepository.java:8–9의 잠금으로 마지막 파일 행을 보호한다. handover-card-policy.md:706과 일치한다. 카드 자체의 유효 참조는 FileJpaRepository.java:64–75에서 확인한다.
- user/application/service/WithdrawalCleanupService.java:102–121은 소유자 후보를 등록하고 처리 후 잔여 파일이 있으면 실패 작업으로 유지한다. 공유 객체는 다른 소유자 참조가 남으면 보존된다. 임시 24시간, 개체 30일, 기록 복구 기한과 정정 이력은 photo-album-policy.md:42 및 file-lifecycle.md의 규칙을 따른다.
- global/monitoring/OperationalEvents.java:33–109와 application-monitoring.md:17–48의 구조화 이벤트 및 Micrometer를 사용한다. 실제 프로세스에서 UPSTREAM_FAILURE와 FILE_CLEANUP 실패를 기록했다. 기존 FileCleanupIntegrationTest.java:254–263은 실패 후 재처리, 333–357은 첨부 경쟁을 다룬다. 실험은 실제 MySQL 잠금과 별도 JVM을 사용한다.

## Timeout 및 전파

global/storage/S3Config.java:14–23는 리전만 지정한다. build.gradle:36의 SDK 2.31.77 바이트코드에서 HTTP 기본 연결 2초, 읽기 30초, 기본 retry mode LEGACY를 확인했다. 배포 환경의 SDK 설정에 따라 달라질 수 있다. 기본 LEGACY는 최초 포함 최대 4회, 일반 오류 100ms 및 throttling 500ms 기준 지수 지터, 최대 지연 20초다. 재시도 가능 오류, 토큰 예산과 시도 한도가 적용된다. 전역 API 및 attempt 제한은 기본 미설정이다. PUT의 전체 상한을 소켓 제한의 단순 합으로 확정할 수 없다. [AWS SDK timeout](https://docs.aws.amazon.com/sdk-for-java/latest/developer-guide/timeouts.html) [Retry 전략](https://docs.aws.amazon.com/sdk-for-java/latest/developer-guide/retry-strategy.html)

file/infrastructure/storage/S3FileStorageAdapter.java:25–33,49–55는 DELETE만 전체 15초, 시도 5초를 지정한다. SDK 재시도와 대기는 전체 제한에 포함된다. 삭제 N회는 S3 구간만 최대 15N초, 실패 간 지연 최소 300(N−1)초에 스케줄러 대기 및 DB 시간이 더해진다. 전체 복구 상한은 없다. 업로드와 삭제 모두 외부 호출 중 DB 연결 및 잠금을 점유할 수 있다. application-prod.yml:9의 Hikari 대기 기본값은 30초다.

auth/infrastructure/config/RestTemplateConfig.java:11–12의 기본 RestTemplate을 KakaoOAuthClient.java:117,146과 GoogleOAuthClient.java:158,173에서 사용한다. 별도 timeout/retry 지정은 확인되지 않았다. notification/infrastructure/expo/ExpoPushProperties.java:24–34와 ExpoPushClient.java:125–157은 기본 연결 5초, 읽기 15초, 최대 3회, 1초부터 두 배 지연, 429·5xx와 전송 실패 재시도를 적용한다.

## 비교 선택

B는 요청 레코드 자체가 복구 작업이다. 별도 Outbox는 같은 DB 작업을 다시 전달하는 비용이 생기므로 생략했다. 기존 삭제는 이미 영속화되어 있다. C는 사전 기록 없이 남은 객체도 찾는다. 단일 서비스에서 분산 Saga 및 MSA는 분석 범위에 한정했다. 다중 인스턴스 환경에서는 공통 시각, 임대 또는 펜싱, 키 재사용 금지와 소유권 검증이 추가로 필요하다.

## 로컬 확인 결과

MySQL 8.0.46, Java 21, 실험용 HTTP fixture를 사용한 첫 전체 실행은 results/20261229-132248-a3989a50/에 있다. A는 S01·04·05·07을 통과했고 S02·03·06에서 각각 1개 객체가 남았다. S03은 실제 JVM 종료 코드 73, S06은 HTTP 서버의 성공 기록과 SDK timeout을 대조했다. B는 취소 작업 재처리 또는 동일 키 재생, C는 목록 대조로 세 사례를 복구했다. 보호 객체 손실은 관측되지 않았다.

S12의 정상 조회 4건 중 A와 C는 첫 실행에서 4건 실패했다. B는 0건이었다. Smoke 재실행에서는 A 4건, B와 C 0건이었다. A 로그에 Hikari 4개 활성 연결 및 2.5초 대기 초과가 기록됐다. C도 업로드 경로에서 A와 같은 DB 점유 구조를 사용한다. 조회 성공 여부는 요청 순서와 SDK 지터에 따라 달라진다. 장애 전파가 관측됐으므로 실제 운영 설정에 가까운 반복 실험 후 저장소 동시성 제한 및 차단 정책의 필요성을 판단한다.

HTTP fixture는 실제 SDK 요청, 네트워크 지연, 성공 후 응답 유실을 재현하는 작은 메모리 저장소다. LocalStack에서의 호환성과 처리량을 확인하려면 README.md에 따라 Docker 실험을 실행한다.


## 정식 ABC 검증과 D 선정

20261229-140713-19ec0b34의 원본 JSON 117개를 재집계했다. A/B/C 통과는 각각 28/39, 39/39, 37/39다. A에서 S02·03·06마다 3개씩 고아가 남았다. 전 방식에서 유효 객체 누락과 보호 객체 손실은 0건이었다.

A는 커밋 99b8e38의 실제 서비스다. 세 방식은 같은 입력과 장애, 풀, SDK 제한을 사용한다. B는 별도 SQL 작업·고정 PNG·재생 경로를 사용하며 이미지 검사와 전체 DTO 처리가 다르다. C는 기존 업로드에 단일 JVM 게이트와 LIST를 더한다. S03은 JVM halt(73)과 새 프로세스의 상태 확인으로 판정한다. S06은 성공한 PUT 응답을 6초 늦춰 SDK timeout을 발생시킨다. 실제 AWS 네트워크 장애와 동등한 재현은 아니다.

S12에서 A/C는 각각 46회 PUT이 503으로 끝났고 정상 조회 8건이 실패했다. Hikari 로그에 연결 4개 점유, 대기 4개, 2500ms 초과가 기록됐다. B는 24건의 업로드가 모두 실패했지만 48회 503 이후 원본을 재생해 24회 성공했다. 6회 검증 LIST를 합쳐 78회다. B 복구 후 각 실행에 TEMP 8건이 추가됐다. D는 실패 이후 공개를 방지하기 위해 키만 영속화한다.

lab.tx는 Spring 트랜잭션 시작 전부터 commit/rollback 직후까지의 평균이다. Hikari usage는 연결 대여부터 반환까지의 평균이며 검증과 복구까지 포함한다. 원본 요청별 nearest-rank P95/P99에는 실패도 포함된다. 실험 HTTP, 고정 입력, 가상 대기 및 짧은 반복 횟수 때문에 운영 지연을 예측하기 어렵다.

## D 최종 1회 비교

20261229-143923-3d110620은 MySQL 8.4.13과 LocalStack 4.6.0에서 동시성 8, 풀 4, 대기 2500ms로 실행했다. ABC는 공통 13개, D는 추가 5개를 포함해 18개다. D는 장애 복구 7/7, 전체 18/18, 최종 고아·누락·오삭제·미완료 모두 0건이다.

| S12 | A | D |
|---|---:|---:|
| 업로드 성공/요청 | 0/8 | 0/8 |
| 정상 조회 실패/요청 | 4/4 | 0/4 |
| 연결 대기 초과 | 4 | 0 |
| 평균 트랜잭션 ms | 1850.57 | 5.53 |
| 평균 연결 점유 ms | 758.35 | 3.96 |
| 업로드 P95 ms | 5020.02 | 2557.76 |
| 조회 P95 ms | 2515.51 | 23.69 |
| PUT / LIST / DELETE | 16 / 2 / 0 | 16 / 4 / 16 |
| InnoDB 삽입 / 수정 / 삭제 | 8 / 0 / 0 | 16 / 24 / 8 |

D의 16회 PUT은 최초 8회와 SDK 재시도 8회다. 복구 시 PUT은 0회다. 삭제 16회는 키 8개마다 2회이며 추가 LIST는 상태 검증이다. S12의 복구 관측 시간은 286.43ms로 가상 대기를 제외한다. S03은 재시작을 포함해 10422.56ms였다. LOAD에서 A와 D의 업로드 P95는 55.98ms와 49.37ms, 요청 처리량은 52.79/s와 51.99/s였다. LOAD의 D는 A보다 삽입과 삭제가 각각 8회 많았다. 1회 결과로 성능 차이를 일반화할 수 없다.
