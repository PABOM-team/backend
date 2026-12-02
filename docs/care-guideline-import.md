# 관리 가이드라인 CSV 적재

API-92 `POST /api/v1/admin/care-standards/import`는 ADMIN Bearer 인증과 `multipart/form-data`를 사용한다. `stages`, `items`, `standards`, `stageThresholds`, `descriptions`는 필수 파트다. `environments`는 선택 파트이며 기존 5개만 제출하면 `counts.environments`는 0이다. 환경 파일을 추가하면 다른 기준표와 같은 트랜잭션에서 저장한다.

## 기존 게시 버전에 환경 CSV 한 개 적재

`POST /api/v1/admin/care-standards/environments/import`는 환경 기준표가 비어 있는 기존 PUBLISHED 버전에 환경 행을 최초 1회 추가한다. 버전, 게시 상태, 적용일, 관리 기준과 개체의 루틴·기록은 유지된다. 새 버전을 등록하거나 성장 단계별 관리 기준 자체를 갱신할 경우에는 기존 API-92의 전체 적재를 사용한다.

1. 배포 후 [개발 서버 Swagger](https://dev.api.pabom.app/swagger-ui/index.html)를 열고 `Authorize`에서 ADMIN Access Token으로 인증한다.
2. **기존 게시 버전에 환경 기준표 최초 적재**의 `Try it out`에서 `versionLabel=1.2`, `mode=DRY_RUN`을 입력한다. `environments`에 `pabom_v1_2_environments_DRAFT.csv` 한 개를 첨부한다. 파일명의 DRAFT는 게시 상태와 무관하다.
3. `success.data.valid=true`, `persisted=false`, `environmentsCount=17`을 확인한다. 동일 라벨과 파일을 사용해 `mode=COMMIT`을 실행하면 서버가 모든 검증을 다시 수행하고 환경 행을 한 트랜잭션으로 저장한다. 성공 응답은 `persisted=true`다. 행 수는 CSV에 따라 결정된다.
4. `GET /api/v1/species/{speciesId}/care-standards`의 `guidelineVersion`이 `1.2`인지 확인한다. 원본 파일 기준 `environments`는 레오파드 게코 6개, 크레스티드 게코 6개, 볼파이톤 5개다. 다른 버전이 적용 중이면 API-11은 해당 적용 버전의 환경 기준을 반환한다.

`versionLabel`과 `mode`는 쿼리 파라미터다. multipart 파트는 `environments` 하나다. 이 경로는 `publish`, `effectiveFrom`을 사용하지 않는다.

```bash
CSV=src/docs/care-guidelines/v1_2/pabom_v1_2_environments_DRAFT.csv
BASE_URL=https://dev.api.pabom.app

import_environments() {
  curl --fail-with-body --request POST \
    --header "Authorization: Bearer ${ADMIN_ACCESS_TOKEN}" \
    --form "environments=@${CSV};type=text/csv" \
    "${BASE_URL}/api/v1/admin/care-standards/environments/import?versionLabel=1.2&mode=${1}"
}

import_environments DRY_RUN
# 검증 결과를 확인한 뒤 관리자가 실행한다.
import_environments COMMIT
```

대상 버전이 없으면 404 `GUIDELINE_VERSION_NOT_FOUND`, 미게시 상태면 409 `GUIDELINE_VERSION_NOT_PUBLISHED`다. 환경 행이 하나라도 있으면 두 모드 모두 409 `ENVIRONMENT_STANDARDS_ALREADY_IMPORTED`를 반환한다. 앞선 Dry Run이 성공했어도 다른 요청이 먼저 적재했다면 COMMIT이 거절된다. CSV 오류는 400 `GUIDELINE_IMPORT_INVALID`의 `details.errors`에서 파일명·행·컬럼별로 확인한다. `details.counts.environments`는 유효한 환경 행 수이며 다른 CSV 항목의 수는 0이다.

## 환경 CSV 작성

헤더는 아래 순서를 그대로 사용한다. 파일당 최대 2MB이며 UTF-8 BOM을 허용한다. 쉼표, 따옴표, 개행이 포함된 값은 큰따옴표로 감싸고 내부 큰따옴표는 두 번 적는다. 원문 문구와 출처 문자열은 그대로 저장한다.

| 컬럼 | 필수 | 검증 |
|---|---|---|
| `species_code` | 예 | 종 카탈로그에 존재하고, 대상 버전에 해당 종의 JUVENILE·ADULT 기준이 있어야 한다. 전체 적재는 동봉한 `standards`를, 단독 적재는 저장된 관리 기준을 확인한다. |
| `environment_code` | 예 | 영문 대문자로 시작하는 대문자·숫자·밑줄 1~50자. 버전과 종 안에서 고유하다. |
| `min_value`, `max_value` | 범위형 | 정수부 15자리, 소수부 4자리 이내. 양 끝 값은 함께 입력하며 최솟값은 최댓값 이하여야 한다. `DAY_TEMP`, `NIGHT_TEMP`, `HUMIDITY`에는 필수다. 백분율은 0~100이다. |
| `unit` | 범위형 및 온도·습도 | `C` 또는 `%`. 온도 코드는 `C`, 습도 코드는 `%`를 사용한다. 안내형 행에는 단위를 생략할 수 있다. |
| `description` | 예 | 원문 안내. UTF-8 기준 최대 65,535바이트. |
| `evidence_source_label` | 예 | `교재 확인`, `출처 일치`, `팀 결정: B 우선`, `추론`. |
| `source_refs` | 예 | 원문 출처. UTF-8 기준 최대 65,535바이트. |
| `guideline_version` | 예 | 요청 `versionLabel` 및 다른 버전 컬럼과 동일해야 한다. |

표시명은 현재 알려진 코드의 한국어 명칭을 저장한다. 새 코드는 표시명으로 코드를 사용하며, 표시명 보강에는 스키마 변경이 필요 없다. `교재 확인`은 `TEXTBOOK`, `팀 결정: B 우선`은 `TEAM_JUDGMENT`로 대응한다. `출처 일치`와 `추론`에는 기존 분류에 대응하는 근거가 없어 `evidenceLevel`이 null이다. `evidenceSourceLabel`에는 항상 원본 라벨이 들어간다.

## 버전과 게시

| v1.2가 등록된 경우 | 처리 |
|---|---|
| 기존 v1.2에 환경만 추가 | 환경 행이 없으면 위의 단독 적재 경로를 사용한다. 기존 API-92에 같은 라벨로 전체 파일을 다시 제출하면 409 `GUIDELINE_VERSION_DUPLICATED`가 반환된다. |
| 승인된 신규 버전에 전체 적재 | 원본을 보존하고 사본 6개를 준비한다. `standards`, `stageThresholds`, `descriptions`, `environments`의 `guideline_version`만 승인된 라벨로 맞춘다. 수치·문구를 검토한 뒤 Dry Run과 COMMIT을 수행한다. |

`publish=false`가 기본이며 COMMIT으로 등록하면 DRAFT다. 현재 API에서 이미 등록한 DRAFT를 게시하는 경로는 없다. 게시할 파일은 **미등록 라벨에 동일한 게시 파라미터로 DRY_RUN 후, 승인 시 COMMIT**한다. `publish=true`에는 `effectiveFrom`이 필요하다. 환경을 포함하는 게시 요청에는 카탈로그 전체 종의 JUVENILE·ADULT 기준이 있어야 한다. API-11은 KST 기준 적용일이 지난 최신 PUBLISHED 버전을 사용한다. 이미 게시에 사용한 적용일은 400 `GUIDELINE_IMPORT_INVALID`로 반환하며 오류 위치는 `request.effectiveFrom`이다.

기존 루틴에 지정된 기준 버전과 일정, 과거 기록은 적재로 변경되지 않는다. 기준표 초기화나 개체 성장 단계 변경 등 사용자가 실행하는 기존 동작은 최신 적용 기준을 사용할 수 있다. 공용 성장 단계와 관리 항목 메타데이터는 DRAFT를 포함한 기존 5파일 적재에서도 갱신되며 모든 버전에 영향을 준다. 환경 기준만 갱신할 때는 검토한 기존 5개 파일의 기준과 카탈로그 값을 그대로 사용한다. 환경 행은 개별 개체의 관리 루틴, 오늘 할 일, 관리 기록 생성과 무관하다.

## 개발 서버 실행 예시

아래는 v1.2가 비어 있는 서버에서 실행할 예시다. `BASE_URL`과 `ADMIN_ACCESS_TOKEN`은 개발 서버 값으로 설정한다. 신규 라벨이 필요하면 위 절차에 따라 준비한 사본으로 변수와 파일 경로를 바꾼다.

```bash
CSV_DIR=src/docs/care-guidelines/v1_2
VERSION_LABEL=1.2

import_care_guidelines() {
  curl --fail-with-body --request POST \
    --header "Authorization: Bearer ${ADMIN_ACCESS_TOKEN}" \
    --form "stages=@${CSV_DIR}/pabom_v1_2_stages_FINAL.csv;type=text/csv" \
    --form "items=@${CSV_DIR}/pabom_v1_2_items_FINAL.csv;type=text/csv" \
    --form "standards=@${CSV_DIR}/pabom_v1_2_standards_FINAL.csv;type=text/csv" \
    --form "stageThresholds=@${CSV_DIR}/pabom_v1_2_stage_thresholds_FINAL.csv;type=text/csv" \
    --form "descriptions=@${CSV_DIR}/pabom_v1_2_descriptions_FINAL.csv;type=text/csv" \
    --form "environments=@${CSV_DIR}/pabom_v1_2_environments_DRAFT.csv;type=text/csv" \
    "${BASE_URL}/api/v1/admin/care-standards/import?versionLabel=${VERSION_LABEL}&mode=${1}&publish=${2}${3:-}"
}

# 검증만 실행
import_care_guidelines DRY_RUN false

# 검토 후 DRAFT로 저장하는 경우
import_care_guidelines COMMIT false

# 게시하는 경우 위 DRAFT 저장 대신 이 두 명령을 사용한다.
# EFFECTIVE_FROM은 승인된 YYYY-MM-DD 적용일을 설정한다.
import_care_guidelines DRY_RUN true "&effectiveFrom=${EFFECTIVE_FROM}"
import_care_guidelines COMMIT true "&effectiveFrom=${EFFECTIVE_FROM}"
```

정상 Dry Run은 `valid=true`, `persisted=false`, 원본 6개 기준 `counts.environments=17`을 반환한다. 성공한 COMMIT은 `persisted=true`다. 400 `GUIDELINE_IMPORT_INVALID`의 `details.errors`에서 파일명·행·컬럼·검증 원인을 확인한다. 서버 오류로 저장이 실패하면 전체가 롤백된다. 응답을 받지 못했다면 버전 등록 여부를 먼저 확인한다. 등록된 라벨을 재제출하면 409가 반환된다.

## 조회 및 신규 종

```bash
curl --fail-with-body "${BASE_URL}/api/v1/species/${SPECIES_ID}/care-standards"
```

API-11 응답의 `success.data.environments` 예시다. 같은 버전에 환경 데이터가 없으면 `[]`이며, 특정 코드의 행이 없으면 그 항목이 배열에 포함되지 않는다. 아래처럼 수치 미적용을 명시한 행은 그대로 반환된다.

```json
[
  {
    "environmentCode": "BASKING_TEMP",
    "displayName": "바스킹 온도",
    "minValue": null,
    "maxValue": null,
    "unit": "C",
    "description": "필수 아님",
    "evidenceLevel": "TEXTBOOK",
    "evidenceSourceLabel": "교재 확인",
    "sourceRefs": "표 21.2"
  }
]
```

신규 종은 승인된 `species_code`로 카탈로그를 먼저 등록한다. 기존 종을 포함하는 새 버전의 5개 기준 파일에 신규 종의 승인된 성장 단계별 관리 기준과 관련 임계값·설명을 포함하고, 환경 파일에 승인된 행을 추가한다. Dry Run과 게시 후 API-11에서 신규 종 및 기존 종을 확인한다. 기존 버전의 행은 보존한다.
