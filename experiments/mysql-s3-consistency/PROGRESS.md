- refactor/pabom-119 작업 시작 시 clean. 정책 문서와 서비스 경로 확인.
- Docker 데몬 미실행. 로컬 MySQL 8.0 검증 경로 준비 중.
- 정책 문서, 파일 서비스, 잠금·공유·탈퇴 경로 확인. FINDINGS.md에 근거 기록.
- Lab.java, lab.gradle, compose.yml, proxy.py로 A/B/C 실험 구현. run.py, report.py, 셸 스크립트와 README.md 작성.
- Java 21 컴파일, 기존 Gradle 테스트 강제 재실행, build, Compose config, Python·Bash 문법 확인.
- 로컬 MySQL 8.0.46과 HTTP fixture에서 39개 조합 및 15개 Smoke 실행. 첫 실행에서 버킷 생성 오탐 및 Gradle 재컴파일 중 클래스 누락을 발견해 수정. S12 조회 실패는 실행 오류와 구분해 기록.
- S11 다중 페이지 및 중복 스캔 검증을 추가해 최종 재실행 중. Docker 데몬 미실행으로 MySQL 8.4·LocalStack과 정식 반복 검증은 남음.
- 최종 로컬 실행 results/20261229-132714-6344d423/에서 39개 조합 완료. 실행 오류 0건, 보호 사진 손실 및 유효 참조 누락 0건. S11 정상 객체 4건 보존과 C의 다중 페이지·중복 스캔 확인.
- S01–S07 복구 A 4/7, B·C 7/7. S12 정상 조회 실패 A·C 각각 4/4, B 0/4. 집계 스크립트 재실행 및 결과 검증 완료.
- 남은 검증은 Docker Desktop 또는 로컬 Docker Engine 기동 후 README의 Smoke와 정식 반복 실험이다.

## 운영 적용

- 20261229-140713-19ec0b34의 ABC 원본 117개를 검증했다. 운영 적용 기록은 IMPLEMENTATION.md에서 관리한다.
- 99b8e38을 별도로 빌드하고 D에 현재 서비스와 독립 Flyway 스키마를 적용했다. 첫 D 단독 검증 후 JDBC 구간과 재확인 삭제를 보강했다.
- 20261229-143923-3d110620에서 A/B/C/D 57개 조합을 1회 실행했다. 실행 오류 0건, D 18/18 통과. A의 S02·03·06·12와 C의 S12는 장애가 재현됐다.
- 전체 Gradle 테스트 574개 중 573개 통과, 환경변수 조건부 벤치마크 1개 건너뜀. 빌드 및 git diff --check 통과. 정식 3회 반복은 미실행이다.
