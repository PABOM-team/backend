# AWS 개발(DEV) 환경 구성 가이드

## 1. 개요

`dev` 프로파일은 AWS EC2 기반 개발 서버 환경에서 사용합니다.

공통 설정은 `application.yml`에서 관리하며, 개발 환경에 필요한 설정은
`application-dev.yml`에서 재정의합니다.

기존 `local` 및 `prod` 프로파일에는 영향을 주지 않습니다.

## 2. 데이터베이스 설정

`DB_URL`에는 개발 환경에서 사용하는 전체 JDBC URL을 설정합니다.

### JDBC URL 예시

```text
jdbc:mysql://<DB_ENDPOINT>:3306/<DB_NAME>?useSSL=true&serverTimezone=Asia/Seoul&characterEncoding=UTF-8
```

### 필수 환경 변수

- `DB_URL`: 데이터베이스 연결 주소
- `DB_USERNAME`: 데이터베이스 사용자 이름
- `DB_PASSWORD`: 데이터베이스 비밀번호

Hibernate는 `ddl-auto: validate` 설정을 사용합니다.

Flyway를 통해 버전별 데이터베이스 마이그레이션을 적용한 후
JPA 스키마 검증을 수행합니다.

## 3. 런타임 환경 변수 설정

EC2 초기 구성 시 `/etc/pabom/pabom-dev.env` 파일을 생성합니다.

`deploy/pabom-dev.env.example`을 참고하여 필요한 환경 변수를 설정하고,
서비스 실행 계정만 접근할 수 있도록 권한을 제한합니다.

기존 환경 변수 파일이 존재하는 경우 덮어쓰지 않습니다.

```bash
sudo install -d -m 0750 -o root -g deploy /etc/pabom

sudo test ! -e /etc/pabom/pabom-dev.env && \
  sudo install -m 0640 -o root -g deploy /dev/null /etc/pabom/pabom-dev.env

sudo editor /etc/pabom/pabom-dev.env
```

### 필수 애플리케이션 환경 변수

| 구분 | 환경 변수 | 설명 |
| --- | --- | --- |
| Database | `DB_URL` | DB 연결 주소 |
| Database | `DB_USERNAME` | DB 사용자 이름 |
| Database | `DB_PASSWORD` | DB 비밀번호 |
| JWT | `JWT_SECRET` | JWT 서명 키, 최소 32바이트 |
| Kakao OAuth | `KAKAO_CLIENT_ID` | 카카오 OAuth Client ID |
| Kakao OAuth | `KAKAO_CLIENT_SECRET` | 카카오 OAuth Client Secret |
| Google OAuth | `GOOGLE_CLIENT_ID` | 구글 OAuth Client ID |
| Google OAuth | `GOOGLE_CLIENT_SECRET` | 구글 OAuth Client Secret |
| AWS S3 | `S3_BUCKET` | S3 버킷 이름 |
| AWS | `AWS_REGION` | AWS 리전 |

### OAuth 및 CORS 설정

- Kakao OAuth Callback URL
  - `https://dev.pabom.app/api/v1/auth/kakao/callback`
- Google OAuth Callback URL
  - `https://dev.pabom.app/api/v1/auth/google/callback`
- `AUTH_ALLOWED_ORIGINS`
  - `https://dev.pabom.app`
- `AWS_REGION`
  - `ap-northeast-2`

커넥션 풀, 타임아웃, 로깅, Callback URL 및 Presigned URL 관련 설정은
환경 변수 예시 파일을 참고하여 필요에 따라 재정의할 수 있습니다.

### AWS 인증 정보 관리

AWS SDK의 기본 Credentials Provider Chain을 사용합니다.

EC2에는 필요한 S3 접근 권한만 부여한 IAM Instance Profile을 연결합니다.

다음과 같은 장기 인증 정보는 환경 변수 파일이나 GitHub 저장소에
직접 작성하지 않습니다.

- `AWS_ACCESS_KEY_ID`
- `AWS_SECRET_ACCESS_KEY`

실제 인증 정보 및 시크릿 값은 서버 환경 변수 또는 승인된
시크릿 관리 수단을 통해 관리합니다.

## 4. DEV 프로파일 실행

### JAR 파일 실행

EC2 환경 변수 파일을 사용하여 애플리케이션을 실행합니다.

```bash
set -a
source /etc/pabom/pabom-dev.env
set +a

java -jar build/libs/app.jar
```

### Gradle 실행

필수 환경 변수를 설정한 후 다음 명령어를 실행합니다.

```bash
SPRING_PROFILES_ACTIVE=dev ./gradlew bootRun
```

### systemd 서비스 실행

`deploy/pabom-dev.service`를 통해 애플리케이션을 관리합니다.

systemd 서비스는 실행 시 다음 환경 변수 파일을 자동으로 로드합니다.

```text
/etc/pabom/pabom-dev.env
```

## 5. GitHub Actions 배포 인증

개발 서버 배포 워크플로는 SSH Key 대신 GitHub OIDC를 사용합니다.

GitHub Actions는 AWS IAM Role을 통해 임시 인증 정보를 발급받아
배포 작업을 수행합니다.

### 배포 구성

- 인증 방식: GitHub OIDC
- 배포 파일 저장소: AWS S3
- 원격 명령 실행: AWS Systems Manager(SSM)
- 원격 명령 문서: `AWS-RunShellScript`
- 배포 대상: DEV EC2 인스턴스
- GitHub Environment: `dev`

### IAM Role ARN 형식

```text
arn:aws:iam::<AWS_ACCOUNT_ID>:role/<GITHUB_ACTIONS_ROLE_NAME>
```

### 배포 파일 저장 경로

```text
s3://<S3_BUCKET_NAME>/deploy/dev/<COMMIT_SHA>/
```

커밋 SHA를 기준으로 배포 파일을 구분하여 저장합니다.

실제 S3 버킷 이름과 리전은 AWS 콘솔 또는 AWS CLI를 통해 확인합니다.

```bash
aws s3api head-bucket \
  --bucket <S3_BUCKET_NAME>

aws s3api get-bucket-location \
  --bucket <S3_BUCKET_NAME>
```

## 6. GitHub OIDC 및 IAM 권한 설정

GitHub Actions에서 사용하는 IAM Role은 다음 OIDC 조건을 허용해야 합니다.

### OIDC Trust Policy 조건

- Subject: `repo:PABOM-team/backend:environment:dev`
- Audience: `sts.amazonaws.com`

### GitHub Actions IAM 권한

최소 권한 원칙에 따라 다음 작업만 허용합니다.

- 지정된 S3 배포 경로에 파일 업로드
- 지정된 DEV EC2 인스턴스에 SSM 명령 실행
- SSM 명령 실행 결과 조회

### IAM Policy 예시

```json
{
  "Version": "2012-10-17",
  "Statement": [
    {
      "Sid": "UploadDevRelease",
      "Effect": "Allow",
      "Action": "s3:PutObject",
      "Resource": "arn:aws:s3:::<S3_BUCKET_NAME>/deploy/dev/*"
    },
    {
      "Sid": "SendCommandToDevInstance",
      "Effect": "Allow",
      "Action": "ssm:SendCommand",
      "Resource": [
        "arn:aws:ssm:<AWS_REGION>::document/AWS-RunShellScript",
        "arn:aws:ec2:<AWS_REGION>:<AWS_ACCOUNT_ID>:instance/<EC2_INSTANCE_ID>"
      ]
    },
    {
      "Sid": "ReadCommandResult",
      "Effect": "Allow",
      "Action": "ssm:GetCommandInvocation",
      "Resource": "*"
    }
  ]
}
```

실제 AWS 리소스 식별자는 AWS 콘솔에서 확인하여 설정합니다.

## 7. EC2 사전 구성

### 필수 구성 요소

- Java 21
- AWS CLI v2
- curl
- AWS Systems Manager Agent
- IAM Instance Profile
- systemd 서비스

SSM Agent는 정상적으로 실행 중이어야 하며,
EC2 Instance Profile에는 SSM 관리 노드 권한이 필요합니다.

```text
AmazonSSMManagedInstanceCore
```

### EC2 배포 파일 접근 권한

EC2는 S3에 저장된 배포 파일을 다운로드할 수 있어야 합니다.

기존 애플리케이션의 S3 접근 권한과 별도로 배포 경로에 대한
읽기 권한이 설정되어 있는지 확인합니다.

```json
{
  "Version": "2012-10-17",
  "Statement": [
    {
      "Sid": "ReadDevDeploymentBundles",
      "Effect": "Allow",
      "Action": "s3:GetObject",
      "Resource": "arn:aws:s3:::<S3_BUCKET_NAME>/deploy/dev/*"
    }
  ]
}
```

### KMS 암호화 사용 시 추가 권한

고객 관리형 KMS Key를 사용하는 경우 다음 권한이 필요할 수 있습니다.

- EC2 IAM Role
  - `kms:Decrypt`
- GitHub Actions IAM Role
  - `kms:Encrypt`
  - `kms:GenerateDataKey`

일반적인 S3 관리형 암호화(SSE-S3)를 사용하는 경우
위 KMS 권한은 필요하지 않습니다.

## 8. 배포 프로세스

GitHub Actions와 AWS SSM을 통해 개발 서버 배포를 수행합니다.

### 배포 절차

1. GitHub Actions에서 애플리케이션 빌드
2. 배포 파일을 S3에 업로드
3. AWS SSM을 통해 EC2 배포 명령 실행
4. 배포 파일 다운로드 및 체크섬 검증
5. 기존 애플리케이션 파일 백업
6. 신규 JAR 파일 설치
7. systemd 서비스 재시작
8. Health Check 수행
9. 배포 성공 여부 확인

### 배포 파일 및 서비스 정보

| 항목 | 설정 |
| --- | --- |
| 애플리케이션 경로 | `/opt/pabom/app.jar` |
| 환경 변수 경로 | `/etc/pabom/pabom-dev.env` |
| systemd 서비스 | `pabom-dev.service` |
| 애플리케이션 실행 계정 | `deploy` |
| JAR 파일 소유권 | `deploy:deploy` |
| 환경 변수 파일 소유권 | `root:deploy` |
| 환경 변수 파일 권한 | `0640` |

### 배포 실패 처리

배포 과정에서 오류가 발생하는 경우 다음 작업을 수행합니다.

- 기존 JAR 파일 복원
- 기존 systemd 서비스 설정 복원
- 애플리케이션 재시작
- Health Check 재수행

배포 과정에서 기존 환경 변수 파일을 출력하거나 덮어쓰지 않습니다.

AWS SSM의 `AWS-RunShellScript`는 Linux에서 root 권한으로 실행되므로
IAM 권한 및 배포 대상 인스턴스를 제한합니다.

## 9. 자동 배포 활성화 전 체크리스트

- [ ] S3 버킷 및 리전 확인
- [ ] GitHub OIDC Provider 설정 확인
- [ ] IAM Role Trust Policy 확인
- [ ] GitHub Actions IAM 최소 권한 확인
- [ ] EC2 Instance Profile 확인
- [ ] SSM Agent 정상 동작 확인
- [ ] SSM Managed Nodes에서 EC2 연결 상태 확인
- [ ] S3 배포 경로 접근 권한 확인
- [ ] Java 21 설치 확인
- [ ] 필수 환경 변수 파일 생성 확인
- [ ] 환경 변수 파일 소유권 및 접근 권한 확인
- [ ] systemd 서비스 설정 확인
- [ ] Health Check 정상 동작 확인
- [ ] 배포 실패 시 롤백 동작 확인

모든 설정을 검증하기 전까지 GitHub Actions의
`DEV_DEPLOY_ENABLED` 변수를 `false`로 유지합니다.

검증 완료 후 `true`로 변경하여 자동 배포를 활성화합니다.

워크플로는 기존 조건을 유지합니다.

```yaml
if: vars.DEV_DEPLOY_ENABLED == 'true'
```

## 10. 보안 관리 원칙

- 실제 데이터베이스 비밀번호를 저장소에 커밋하지 않습니다.
- JWT Secret 및 OAuth Client Secret을 저장소에 커밋하지 않습니다.
- AWS Access Key 및 Secret Access Key를 직접 저장하지 않습니다.
- AWS 계정 ID, EC2 인스턴스 ID, RDS 엔드포인트 및 S3 버킷 이름은
  공개 문서에서 플레이스홀더로 대체합니다.
- 환경 변수 파일은 서버 내부에서 관리합니다.
- CI/CD 로그에 환경 변수 및 시크릿 값을 출력하지 않습니다.
- IAM 권한은 최소 권한 원칙에 따라 설정합니다.
- GitHub OIDC 기반의 임시 인증 정보를 사용합니다.
- 개발 환경과 운영 환경의 인증 정보 및 접근 권한을 분리합니다.

본 문서는 개발 서버 구성 및 배포 절차를 설명하기 위한 문서이며,
실제 인프라 식별자와 인증 정보는 포함하지 않습니다.
