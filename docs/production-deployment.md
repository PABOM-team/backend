# 운영 배포

운영은 `main`과 `api.pabom.app`, 개발은 `develop`과 `dev.api.pabom.app`을 사용한다. 운영 JAR은 EC2의 `/opt/pabom-prod/releases/<SHA>/app.jar`에, 설정은 `/etc/pabom/pabom-prod.env`에 둔다. **단일 EC2에서 systemd를 재시작하므로 배포나 복구 중 서비스가 중단될 수 있다.** 마이그레이션이 있는 릴리스는 DB 잠금과 데이터 보정에 필요한 시간까지 반영해 점검 시간을 확보한다.

## 파이프라인

| 워크플로 | 실행 범위 |
| --- | --- |
| `.github/workflows/ci.yml` | `workflow_call`로만 실행되는 공통 빌드. 배포 권한과 Environment 없이 검증하고 같은 호출 실행에 artifact를 저장한다. |
| `.github/workflows/deploy-dev.yml` | `develop` PR·push의 개발 검증. `develop` push 및 `DEV_DEPLOY_ENABLED=true`일 때만 기존 `dev` 환경을 사용해 배포한다. |
| `.github/workflows/deploy-prod.yml` | `main` PR·push의 운영 검증. `main` push 및 `PROD_DEPLOY_ENABLED=true`일 때만 `production` 환경을 사용해 배포한다. |

수동 실행은 이전과 같이 CI 전용이다. `main` ref는 운영 워크플로에서, 그 외 ref는 개발 워크플로에서 검증한다. 각 push·PR은 대상 워크플로 하나만 공통 CI를 호출하며, 배포 Job에만 OIDC 토큰 발급 권한이 있다. 운영 워크플로는 새 파일의 실행 번호가 처음부터 시작하므로 기존 EC2 순서 기록보다 높은 번호 구간을 사용한다.

| 단계 | 동작 |
| --- | --- |
| Validate | `main` PR의 소스 브랜치는 `develop`이어야 한다. 기존 `develop` PR 브랜치 이름 정책은 유지한다. `main` PR은 대상 브랜치의 기준 SHA, push는 이전 main SHA와 비교해 기존 SQL·Java 마이그레이션 파일의 변경·삭제와 신규 버전 역전을 검사한다. |
| Test & Build | Java 21, Gradle 캐시, 전체 테스트와 `bootJar`를 사용한다. `main` 검증을 통과한 실행의 SHA별 artifact와 체크섬을 내려받는다. EC2는 SSM 명령에 고정된 JAR·스크립트·unit 체크섬을 검증한다. |
| Migration Check | 일회성 MySQL 8.4에서 이전 main의 최신 버전까지 적용하고 기존 행을 넣는다. 신규 버전이 없는 경우 후보의 직전 버전부터 확인한다. 같은 JAR로 업그레이드 및 빈 DB 설치를 각각 실행하고, `prod` 프로필의 Hibernate `validate`, 앱 헬스, 이력과 Flyway checksum을 검사한다. |
| Deploy Preflight | 배포는 저장소 토글이 켜진 main push만 가능하다. Environment 보호 규칙과 최신 main SHA 확인을 거친 뒤, EC2에서 파일 권한, 디스크 여유, 체크섬, 운영 설정, DB 연결 및 Flyway 이력을 점검한다. Pending 마이그레이션이 있으면 SHA별 승인과 해당 RDS의 최근 수동 스냅샷이 필요하다. |
| Production Deploy | OIDC → S3 → SSM 방식으로 전달한다. GitHub 작업 동시성과 EC2 파일 락을 사용한다. SSM 요청 직전에 main SHA를 다시 확인하고 EC2에 활성화 시도의 실행 번호를 기록해 지연된 이전 명령을 차단한다. 현재 릴리스 링크는 원자적으로 교체한다. 실행 중인 배포는 새 푸시로 취소되지 않는다. 이전 JAR은 릴리스 디렉터리에 보존된다. |
| Health & Rollback | systemd active 및 내부·외부 `/api/v1/health`의 HTTP 200과 `status=UP`을 최대 30회 확인한다. 요청당 연결 3초, 전체 5초, 재시도 간격 3초다. 실패한 실행은 이전 버전 복구가 성공해도 실패로 기록한다. 성공 SHA는 GitHub Actions 요약과 SSM 출력에 표시된다. |

Flyway는 패키지에 들어간 SQL·Java 마이그레이션을 실행한다. 기존 Java 버전 `20261129000100`에는 Flyway checksum이 없으므로 기존 파일은 Git 비교로 보호한다. 신규 Java 마이그레이션에는 버전과 함께 고정된 checksum을 정의한다. CI는 테스트 자격증명과 로컬 서비스 DB만 사용한다.

## GitHub 설정

| 위치 | 변수 또는 비밀 | 설정 |
| --- | --- | --- |
| Repository Variables | `PROD_DEPLOY_ENABLED` | 초기값 `false` 또는 미설정. Job 시작 전 평가한다. |
| Environment `production` Variables | `PROD_AWS_REGION` | 운영 EC2와 배포 버킷의 리전 |
| Environment `production` Variables | `PROD_AWS_ROLE_ARN` | 운영 GitHub Actions OIDC 역할 ARN |
| Environment `production` Variables | `PROD_DEPLOY_BUCKET` | 운영 번들을 저장할 기존 비공개 S3 버킷 |
| Environment `production` Variables | `PROD_INSTANCE_ID` | 운영 EC2 인스턴스 ID |
| GitHub Secrets | 배포에 필요한 항목 없음 | AWS 자격증명은 OIDC로 발급한다. 애플리케이션 비밀은 운영 EC2에서 관리한다. |

Settings → Environments에서 `production`을 만들고 배포 가능 브랜치를 `main` 하나로 지정한다. 저장소 플랜이 지원하면 required reviewers와 self-review 방지를 설정한다. 기존 branch protection 또는 ruleset에 `Build and validate`가 필수 검사로 등록되어 있다면 분리 후 PR에서 실행된 `build / Build and validate` 검사로 바꾼다. `Check main PR source branch` 및 `Check develop PR branch name`의 각 대상 브랜치 요구는 유지한다. GitHub Settings → Rules 또는 Branches에서 현재 설정과 새 실행의 실제 검사 이름을 대조한다. OIDC trust policy의 audience는 `sts.amazonaws.com`, subject는 `repo:<OWNER>/<REPO>:environment:production`으로 제한한다. Actions 역할에 운영 버킷의 `deploy/prod/*` 업로드, 대상 EC2와 `AWS-RunShellScript`에 한정한 SSM 명령 실행 및 결과 조회를 부여한다. 개발의 `dev` 환경과 역할은 기존 설정을 사용한다. [GitHub 배포 환경 및 동시성](https://docs.github.com/en/actions/how-tos/deploy/configure-and-manage-deployments/control-deployments) · [재사용 워크플로 검사 이름](https://docs.github.com/en/enterprise-cloud@latest/repositories/configuring-branches-and-merges-in-your-repository/managing-rulesets/troubleshooting-rules)

## EC2와 RDS 준비 후 설정

1. 운영 RDS MySQL 8.4에 앱 스키마와 전용 계정을 준비한다. 계정의 DDL·DML 권한은 해당 스키마에 한정한다. RDS는 비공개로 두고 운영 EC2 보안 그룹에서만 3306 연결을 허용한다. RDS CA 루트를 EC2 Java 21의 신뢰 저장소에 등록하고, 실제 RDS 엔드포인트와 `sslMode=VERIFY_IDENTITY`를 사용한다. [RDS MySQL 인증서 및 Java 신뢰 저장소](https://docs.aws.amazon.com/AmazonRDS/latest/UserGuide/ssl-certificate-rotation-mysql.html)
2. 운영 EC2에서 Java 21, AWS CLI, SSM Agent, curl, jq, util-linux의 flock 및 Nginx를 준비한다. 인스턴스 역할에 SSM 접속, 운영 배포 prefix 읽기, 애플리케이션용 운영 S3 권한, RDS 인스턴스·스냅샷 조회 권한을 부여한다. 기존 운영 버킷의 접근 제어와 객체 수명 정책을 확인한다.
3. 운영 EC2에 전용 계정과 설정을 준비한다. 아래 명령은 Bash를 기준으로 한다.

   ```bash
   sudo groupadd --system pabom-prod
   sudo useradd --system --gid pabom-prod --home-dir /opt/pabom-prod --shell "$(command -v nologin)" pabom-prod
   sudo install -d -o root -g root -m 0755 /opt/pabom-prod /opt/pabom-prod/releases
   sudo install -d -o root -g root -m 0750 /etc/pabom
   sudo install -o root -g root -m 0600 deploy/pabom-prod.env.example /etc/pabom/pabom-prod.env
   sudoedit /etc/pabom/pabom-prod.env
   sudo install -o root -g root -m 0644 deploy/pabom-prod.service /etc/systemd/system/pabom-prod.service
   sudo systemctl daemon-reload
   sudo systemctl enable pabom-prod.service
   ```

   같은 이름의 계정이나 설정이 이미 있으면 생성 명령 대신 기존 권한과 내용을 확인한다. 예시 파일을 기존 운영 설정 위에 복사하면 비밀값이 사라진다. 배포 번들의 unit과 호스트 unit은 일치해야 한다. 최초 시작은 배포 단계에서 수행한다.
4. 환경 파일에 운영 DB, 별개의 32바이트 이상 JWT/EXPORT_HMAC 키, 운영 OAuth 자격증명, S3 버킷, CORS 허용 출처를 입력한다. 운영 OAuth 콘솔에 `https://api.pabom.app/api/v1/auth/{provider}/callback` 및 앱을 사용하는 경우 `app-callback`을 실제 제공자별로 등록한다. Expo Push를 사용하면 운영 토큰도 입력한다.

## DNS와 HTTPS

1. DNS `api.pabom.app`을 운영 EC2의 고정 공개 주소로 연결한다. 보안 그룹에서 필요한 80/443을 허용하고, 8081은 localhost 바인딩을 유지한다.
2. Nginx에 `server_name api.pabom.app`을 지정한다. 해당 도메인 인증서를 발급·설치하고 자동 갱신을 확인한다. 80은 HTTPS로 리디렉션한다. TLS 서버 블록에 다음 프록시를 설정한다.

   ```nginx
   client_max_body_size 51m;
   location / {
       proxy_pass http://127.0.0.1:8081;
       proxy_set_header Host $host;
       proxy_set_header X-Forwarded-Host $host;
       proxy_set_header X-Forwarded-Proto $scheme;
       proxy_set_header X-Forwarded-For $remote_addr;
   }
   ```

3. `nginx -t` 후 reload한다. 운영 EC2에서도 공개 도메인의 DNS 및 인증서 검증이 되어야 한다. 최초 배포 후 `curl --fail https://api.pabom.app/api/v1/health`와 운영 OAuth 경로를 확인한다.

## 마이그레이션 승인, 최초 배포와 장애 대응

1. Pending SQL·Java 전체를 검토한다. 특히 테이블·컬럼 제거, 데이터 제거, 제약 변경, DDL 잠금 및 백필을 살펴보고, 필요하면 데이터가 있는 복원본에서 검증한다. 운영 배포 전에 RDS 자동 백업 및 PITR 설정과 복구 권한을 확인한다.
2. 대상 RDS의 수동 스냅샷을 만들고 `available`을 확인한다. 검토한 main SHA, DB 인스턴스 식별자, 스냅샷 식별자를 공백으로 구분해 `/etc/pabom/approved-prod-migration`에 한 줄로 기록한다. 파일 소유권과 권한은 `root:root 0600`이다. 스크립트는 RDS 리소스 ID, 앱 DB 호스트·포트와 연결된 인스턴스, 스냅샷 유형/상태, 원본 스냅샷 생성 후 24시간 이내 여부를 확인한다. 첫 배포의 빈 DB에도 이 승인 절차를 적용한다.
3. 설정 중에는 `PROD_DEPLOY_ENABLED=false` 상태에서 main CI가 성공하고 배포 Job이 건너뛰어지는지 확인한다. EC2, RDS, 운영 환경과 스냅샷을 준비한 후 Repository Variables에서 `true`로 바꾼다. 다음 main push가 배포를 시작한다. Environment 승인이 걸려 있으면 이때 해당 push SHA를 확인하고 스냅샷과 SHA 승인 파일을 준비한 뒤 승인한다.
4. 장애 시 GitHub의 SHA/SSM 결과, AWS Systems Manager에서 권한이 있는 운영자만 조회하는 명령 출력, EC2의 `journalctl -u pabom-prod.service`를 확인한다. Pending 변경 없이 배포했고 이전 JAR의 Flyway 검증이 통과할 때만 이전 JAR을 자동 복구하며, 두 헬스 체크를 다시 실행한다. 최초 배포, 스키마 변경, 이전 JAR 검증 또는 복구 실패 시 서비스가 중지되고, 기존 릴리스 파일은 보존된다.
5. 스키마 변경 실패 시 쓰기를 중단한 상태에서 Flyway 이력과 실제 테이블 상태를 함께 점검한다. MySQL DDL 일부가 이미 커밋됐을 수 있다. 검토된 후속 수정으로 진행하거나 수동 스냅샷/PITR을 별도 RDS에 복원하고 데이터 및 호환 JAR을 검증한 후 운영 접속을 전환한다. 스냅샷 시점 이후 쓰기 손실 범위를 판단한다. 배포 코드에서 DB 자동 롤백, Flyway `clean` 또는 `repair`를 실행하지 않는다.
