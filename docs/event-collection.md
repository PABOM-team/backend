# 사용자 행동 이벤트 수집 및 성과 지표 관리

## 데이터 흐름

앱은 화면 이동과 사용자 행동을 API-90으로 전송한다. 서버는 실제 업무 변경이 성공할 때 같은 트랜잭션에서 SERVER 이벤트를 기록한다. 두 경로 모두 `events`를 사용한다. API-91은 ADMIN 요청을 확인한 후 저장된 이벤트 또는 사용자별 관찰 지표의 CSV를 생성하고 다운로드로 전송한다.

## 이벤트 정의

신규 저장은 CLIENT EV-04·EV-08과 SERVER EV-10·EV-12의 4개다. 기존 24개 정의와 이미 저장한 행은 보존한다. 속성은 선택이다. 활성 CLIENT 이벤트의 허용되지 않은 속성 키는 버린다. props가 객체가 아니면 `INVALID_PROPS`다.

| ID | 이벤트 | 주체 | 발생 조건 | 속성 | 신규 저장 |
|---|---|---|---|---|---|
| EV-01 | `page_viewed` | CLIENT | 화면 진입 | `screen_id`, `referrer_screen` | 비활성 |
| EV-02 | `login_succeeded` | SERVER | OAuth 로그인 성공 | `is_new_user` | 비활성 |
| EV-03 | `signup_completed` | SERVER | 약관 동의로 가입 완료 | `marketing_opt_in` | 비활성 |
| EV-04 | `pet_registration_started` | CLIENT | 개체 등록 화면 진입 시 최초 1회 | `entry`는 `WELCOME`, `PETS_EMPTY`, `PETS_LIST`, `HANDOVER` 또는 `UNKNOWN` | 활성 |
| EV-05 | `pet_registered` | SERVER | 개체 등록 성공 | `species_code`, `stage_certainty`, `has_photo`. `acquisition_type` 미수집 | 비활성 |
| EV-06 | `routine_reviewed` | CLIENT | 등록 직후 일정 확인 | `changed_count` | 비활성 |
| EV-07 | `routine_modified` | SERVER | 일정 주기 또는 활성 상태 변경 | `item_code`, 제공된 `reason_code`. `change_type` 미수집 | 비활성 |
| EV-08 | `today_viewed` | CLIENT | 오늘 화면 최초 데이터 렌더링 | `due_count`, `overdue_count`, `done_count`, `view_date` | 활성 |
| EV-09 | `task_check_opened` | CLIENT | 체크 시트 열림 또는 원탭 체크 시작 | 양의 정수 `routine_id`, `item_code` | 비활성 |
| EV-10 | `task_completed` | SERVER | 할 일 완료 저장 성공 | `item_code`, `outcome`, `has_value`, `duration_ms` | 활성 |
| EV-11 | `task_deferred` | SERVER | 건너뛰기 또는 미루기 성공 | `item_code`, `type`은 `skip` 또는 `postpone`. `days` 미수집 | 비활성 |
| EV-12 | `record_created_manual` | SERVER | 직접 기록 저장 성공 | `item_code`, `backdated`, `duration_ms` | 활성 |
| EV-13 | `history_viewed` | CLIENT | 이력 표시 또는 필터 변경 | `filter_item`. `filter_pet`, `filter_period` 보류 | 비활성 |
| EV-14 | `record_detail_opened` | CLIENT | 기록 상세 열기 | `item_code`, 0 이상 정수 `age_days` | 비활성 |
| EV-15 | `record_changed` | SERVER | 기록 정정·삭제·복구 성공 | `change_type`은 `edit`, `delete`, `restore`. `fields` 미수집 | 비활성 |
| EV-16 | `report_task_created` | SERVER | 신고 할 일 생성 | `report_type`, `trigger`. 정의만 등록 | 비활성 |
| EV-17 | `report_prep_viewed` | CLIENT | 신고 준비 화면 열기 | 음수를 허용하는 정수 `days_left`. `report_type` 보류 | 비활성 |
| EV-18 | `report_field_copied` | CLIENT | 신고 준비 필드 복사 | `report_type`, `field` 보류 | 비활성 |
| EV-19 | `wims_link_clicked` | CLIENT | 야생동물종합관리시스템 링크 열기 | `report_type` 보류 | 비활성 |
| EV-20 | `report_status_changed` | SERVER | 신고 상태 변경 | `report_type`, `from`, `to`. 정의만 등록 | 비활성 |
| EV-21 | `handover_card_created` | SERVER | 인계 카드 생성 | `include_routines`, `include_history_days`. 정의만 등록 | 비활성 |
| EV-22 | `handover_card_viewed` | CLIENT | 인계 카드 미리보기 열기 | Boolean `logged_in` | 비활성 |
| EV-23 | `handover_card_accepted` | SERVER | 인계 카드 수락 | 속성 없음. 정의만 등록 | 비활성 |
| EV-24 | `legal_guide_viewed` | CLIENT | 신고 제도 안내 화면 열기 | `entry` 보류 | 비활성 |

## API-90 클라이언트 연동

`POST /api/v1/events`에 `application/json`으로 전송한다. 유효한 Access Token을 `Authorization: Bearer …`로 전달한다. 연결할 사용자 ID는 서버가 인증 정보에서 결정한다.
`deviceId`, `sessionId`, 항목별 `eventId`는 필수 UUID다. `name`과 오프셋이 있는 ISO-8601 형식의 `occurredAt`도 필수다.
`appVersion`은 선택이며 숫자로 시작하는 버전 코드, `screenId`는 선택이며 `SCR-*` 코드다.
배치의 선택 필드 `platform`은 `IOS` 또는 `ANDROID`다. 생략 또는 JSON null이면 null로 저장한다.

```json
{
  "deviceId": "550e8400-e29b-41d4-a716-446655440001",
  "sessionId": "550e8400-e29b-41d4-a716-446655440002",
  "appVersion": "1.0.0",
  "platform": "IOS",
  "events": [
    {
      "eventId": "550e8400-e29b-41d4-a716-446655440008",
      "name": "pet_registration_started",
      "occurredAt": "2026-12-18T08:58:00+09:00",
      "props": {"entry": "PETS_EMPTY"}
    },
    {
      "eventId": "550e8400-e29b-41d4-a716-446655440003",
      "name": "today_viewed",
      "occurredAt": "2026-12-18T09:00:00+09:00",
      "screenId": "SCR-H01",
      "props": {"due_count": 3, "overdue_count": 0, "done_count": 1, "view_date": "2026-12-18"}
    }
  ]
}
```

프론트엔드는 다음 시점에 이벤트를 큐에 추가한다.

- EV-04는 개체 등록 화면에 진입할 때 최초 1회 전송한다. 진입 판단은 화면을 표시하는 앱이 담당한다. 기존 소문자 `welcome`과 `handover`는 해당 대문자 값으로 정규화한다. `pets`와 `today_empty`는 신규 진입 위치를 확정할 수 없어 `UNKNOWN`으로 저장한다. 앱에서 `PETS_EMPTY`와 `PETS_LIST`를 명시한다.
- EV-08은 오늘 화면의 첫 데이터 렌더링 시 전송한다. 단순 새로고침이나 다른 날짜 조회에서는 수집하지 않는다. 같은 날이라도 실제로 화면을 나갔다가 다시 진입하면 수집할 수 있다. 카운트 세 필드는 0 이상인 JSON 정수이며 누락·잘못된 값은 null이다. `view_date`는 해당 화면의 KST 날짜로 달력상 유효한 `YYYY-MM-DD`를 전송한다. 생략·잘못된 날짜는 null이다. `report_count`는 제거하며 구버전 요청의 해당 키만 버린다.
- 시간이 지났거나 토큰이 만료된 이벤트 전송 실패와 화면 렌더링·업무 요청은 독립적으로 처리한다. 비로그인 상태에서는 전송하지 않는다. 네트워크 오류로 같은 행동을 재전송할 때는 동일한 `eventId`를 사용한다.

`202 Accepted` 예시

```json
{
  "resultType": "SUCCESS",
  "success": {"data": {"accepted": 2, "duplicated": 0, "rejected": []}},
  "error": null,
  "meta": {"timestamp": "2026-11-16T00:00:01", "path": "/api/v1/events"}
}
```

- 배치당 1~50건, 실제 본문 기본 최대 65,536바이트, 기기와 세션 각각 기본 분당 60회 제한을 적용한다. 구조 검증은 `400 VALIDATION_FAILED`, 크기 초과는 `413 EVENT_BATCH_TOO_LARGE`, 요청 횟수 초과는 `429 RATE_LIMITED`다.
- 시각의 절대 차이가 정확히 24시간이면 원래 시각을 보존한다. 과거·미래 어느 쪽이든 24시간을 초과하면 `occurred_at`을 서버 `received_at`으로 대체하고 `clock_skew=true`로 저장한다. 기존 과거 7일·미래 5분 거절 범위는 사용하지 않는다. 저장 기준은 UTC, CSV와 지표의 날짜 기준은 KST다.
- 비활성·미등록·SERVER 이벤트는 항목별 `UNKNOWN_EVENT`, 객체 형식 위반은 `INVALID_PROPS`다. 유효한 배치는 모두 거절되어도 202이며 `accepted + duplicated + rejected.length`는 요청 항목 수와 같다. 거절로 확정된 항목은 재시도 큐에서 종료한다.
- 신규 이벤트에는 자유 입력 이름·메모·토큰·사진·인계 코드·URL을 넣지 않는다. 서버는 미허용 키를 제거하며 요청·속성 원문을 로그에 남기지 않는다.
- 401 오류는 `AUTH_REQUIRED`, `TOKEN_INVALID`, `TOKEN_EXPIRED`, `USER_WITHDRAWN`이다. 응답 형식은 기존 공통 오류 응답이다.

```json
{
  "resultType":"FAIL",
  "success":null,
  "error":{"code":"AUTH_REQUIRED","message":"인증이 필요합니다.","details":null},
  "meta":{"timestamp":"2026-12-18T00:00:00","path":"/api/v1/events"}
}
```

## 기록 수행 시간과 SERVER 트랜잭션

API-41 `POST /api/v1/routines/{routineId}/complete`와 API-51 `POST /api/v1/records`는 모두 `uxDurationMs`로 전송한다. 앱은 기록 입력을 시작한 시점부터 저장 버튼을 누를 때까지의 경과 시간을 밀리초 정수로 측정한다. 서버 처리 시간은 포함하지 않는다. 0~600,000ms 양쪽 경계를 포함한다. 누락, null, 음수, 상한 초과, 소수, 문자열 및 범위를 벗어난 정수는 이벤트에 `duration_ms: null`로 남기며 업무 저장은 진행한다. 다른 필드에 대한 `400 VALIDATION_FAILED` 등의 검증은 기존과 같다.

API-41은 기존 `durationMs`를 지원한다. 두 키가 모두 있으면 `uxDurationMs`가 명시적 null이거나 잘못된 값이어도 우선한다. UX 시간을 바꿔도 같은 `clientRequestId` 재시도는 최초 결과와 이벤트를 유지한다.

```json
{"clientRequestId":"550e8400-e29b-41d4-a716-446655440010","occurredAt":"2026-12-18T09:10:00+09:00","outcome":"ATE_ALL","uxDurationMs":2300}
```

API-51은 기존 요청 해시에 포함되는 UX 입력을 재시도할 때 그대로 보낸다. 기존 요청과 다른 해시는 `409 CLIENT_REQUEST_ID_REUSED`다. 예전에 Jackson이 0~600,000 범위의 정수로 변환해 허용한 입력도 재시도 해시 계산에는 기존 변환값을 보존한다. 새 이벤트의 UX 표본은 JSON 정수만 사용한다.

```json
{"clientRequestId":"550e8400-e29b-41d4-a716-446655440011","petId":12,"itemCode":"MEMO","occurredAt":"2026-12-18T07:00:00+09:00","memo":"상태 확인","uxDurationMs":4500}
```

업무 성공 시 같은 트랜잭션에서만 서버 시각으로 이벤트를 남긴다. 업무 롤백과 중복 재시도는 새 이벤트를 만들지 않는다. 실제 처리한 값과 결과를 기록한다.

```json
{"item_code":"FEEDING","outcome":"ATE_ALL","has_value":false,"duration_ms":2300}
```

```json
{"item_code":"MEMO","backdated":true,"duration_ms":4500}
```

EV-12의 `backdated`는 사건 시각이 저장 시각보다 **1시간 초과** 앞설 때 true다. 정확히 1시간이거나 자정 경계를 지나도 시차가 1시간 이하면 false다.

## 저장 구조

| 컬럼 | 의미 |
|---|---|
| `id` | 내부 정렬용 PK |
| `event_uid` | 고유 UUID. CLIENT는 요청 UUID, SERVER는 생성 UUID |
| `event_code`, `event_name`, `source` | 이벤트 코드·이름·CLIENT/SERVER |
| `user_id` | 연결된 사용자 FK. 기존 비로그인 이벤트와 탈퇴 익명화 이벤트는 NULL |
| `device_id`, `session_id`, `screen_id`, `app_version` | 선택 클라이언트 메타데이터 |
| `props_json` | 선택 이벤트 속성 JSON |
| `platform`, `clock_skew` | 선택 단말 플랫폼과 24시간 초과 시각 보정 표시 |
| `occurred_at`, `received_at` | 집계에 쓰는 발생 시각과 서버 수신 시각. DB는 UTC 기준 |
| `is_new_user` | EV-02의 기존 컬럼. 로그인 속성에도 같은 값을 보존 |

## API-91 관리자 CSV 다운로드

`GET /api/v1/admin/exports/{type}`에 ADMIN 사용자의 Bearer 토큰을 보낸다. `type`은 `events` 또는 `metrics`다. `from`과 `to`는 KST 기준 `yyyy-MM-dd`이며 양 끝을 포함해 최대 62일이다. `cohort`와 `accountType`은 선택 필터이며 둘 다 주면 AND로 적용한다.
`includeExcluded` 기본값은 `false`다. `accountType=TEAM`, `DEMO`, `TESTER_NONKEEPER`를 명시해도 `includeExcluded=true`가 필요하다. 잘못된 유형 값은 `400 VALIDATION_FAILED`다.

```bash
curl --fail-with-body -H "Authorization: Bearer ${ADMIN_ACCESS_TOKEN}" \
  'http://localhost:8080/api/v1/admin/exports/events?from=2026-11-01&to=2026-11-29' \
  -o pabom_events_2026-11-01_2026-11-29.csv

curl --fail-with-body -H "Authorization: Bearer ${ADMIN_ACCESS_TOKEN}" \
  'http://localhost:8080/api/v1/admin/exports/metrics?from=2026-12-18&to=2026-12-31&accountType=EVAL&cohort=BETA_2' \
  -o pabom_metrics_2026-12-18_2026-12-31.csv
```

성공은 200, `text/csv; charset=UTF-8`, UTF-8 BOM, `Content-Disposition: attachment; filename=pabom_{type}_{from}_{to}.csv`다. `Content-Length`에는 CSV의 전체 바이트 수를 담는다. 데이터가 없으면 BOM과 헤더만 반환한다. 응답 확정 전 실패는 공통 JSON이며 401 `AUTH_REQUIRED`, 403 `FORBIDDEN`, 400 `EXPORT_TYPE_INVALID` 또는 `VALIDATION_FAILED`, 422 `DATE_RANGE_INVALID`를 사용한다. 가명 키 설정이 유효하지 않으면 500 `INTERNAL_SERVER_ERROR`다.

### events CSV

기간 조건에 맞으면 과거에 저장된 비활성 이벤트도 다운로드에 포함된다.

```csv
event_uid,event_name,source,user_key,device_id,session_id,screen_id,props_json,occurred_at_kst,received_at_kst,account_type,cohort,platform,clock_skew
550e8400-e29b-41d4-a716-446655440003,today_viewed,CLIENT,u_example,550e8400-e29b-41d4-a716-446655440001,550e8400-e29b-41d4-a716-446655440002,SCR-H01,"{""due_count"":3}",2026-11-16T09:00:00+09:00,2026-11-16T09:00:01+09:00,EVAL,BETA_2,IOS,false
```

이벤트 UUID·이름·수집 주체, 사용자 가명 키, 클라이언트 기기·세션·화면 코드, 속성 JSON, 발생·수신 시각 순서이며 계정 유형, 그룹, 플랫폼, 시각 보정 여부가 뒤에 추가된다. 속성이 없으면 유효한 JSON 리터럴 `null`을 출력한다. 발생 시각과 내부 ID 오름차순이며 시각은 ISO-8601 KST 오프셋을 포함한다.

### metrics CSV

M-01~M-03은 기존부터 EV-04·EV-08·EV-10·EV-12를 기반으로 계산한다. 과거 EV-13의 `history_viewed_count`와 CSV 헤더는 호환성을 위해 유지한다.

```csv
user_key,cohort,m01_seconds,m01_within_180s,m02_median_ms,m02_count,m02_within_10s_ratio,m03_active_days_w1,m03_active_days_w2,m03_meets_3days,history_viewed_count,account_type
u_example,BETA_2,142,true,6100,20,0.9,4,3,true,8,EVAL
```

| 지표 | 집계 기준 |
|---|---|
| M-01 최초 개체 등록 소요 시간 | 같은 사용자의 최초 CLIENT EV-04부터 유효한 `due_count > 0`을 가진 첫 CLIENT EV-08까지의 초와 180초 이내 여부를 출력한다. 최초 측정 완료 이후 추가 등록은 결과에 영향을 주지 않는다. 목표는 유효 표본의 80% 이상이 3분 이내 완료하는 것이다. |
| M-02 기록 수고 | SERVER EV-10·EV-12의 유효한 0~600,000ms JSON 정수 `duration_ms`만 사용한다. 중앙값, 표본 수, 10,000ms 이하 비율을 출력하며 비율은 반올림해 소수점 이하 최대 6자리로 출력한다. 표본이 없으면 개수만 0이고 중앙값·비율은 빈 값이다. EV-09와 EV-10의 시간 차는 매칭 정책 확정 후 검토한다. |
| M-03 반복 사용 | SERVER EV-10·EV-12가 발생한 KST 날짜를 주차별로 중복 제거한다. EVAL 계정에서 요청 시작일부터 7일씩 처음 두 주를 사용한다. `to`까지 포함되고 마지막 날 자정 경계가 실제로 지난 주차만 표시한다. 두 주가 완료되면 각 주차 3일 이상일 때 true, 그 외에는 false다. 기간 도중에는 빈 값이다. `duration_ms`가 null이어도 정상 서버 업무 이벤트는 활동에 포함한다. |
| M-04 다시 찾기 | CLIENT EV-13의 발생 횟수만 `history_viewed_count`에 출력한다. EV-14는 events CSV에서 확인한다. 관찰 기반 성공률은 집계하지 않는다. |
| M-05 인계 카드 | EV-23을 연결한 뒤 지표 범위를 검토한다. 현재 metrics CSV에 포함되지 않는다. |

M-01의 시작과 종료는 모두 조회 기간에 있어야 한다. 조회 시작일 이전에 같은 사용자에게 연결된 CLIENT EV-04가 하나라도 있으면 기간 안의 추가 등록은 제외한다. 측정 완료 전 서로 다른 EV-04가 반복된 경우에도 최초 흐름을 이탈한 것으로 판단해 제외한다. 동일 `eventId` 재전송은 중복 저장을 막는다. 짝이 없거나 제외된 사용자 행은 `m01_seconds`와 `m01_within_180s`가 모두 빈 값이며 M-01 달성률 분모에서 제외한다. 원본 이벤트와 M-02·M-03 집계는 그대로 유지한다.

metrics는 기간 내 식별 가능한 이벤트가 있는 사용자와 조건에 맞는 모든 비탈퇴 EVAL 사용자에게 한 행씩 반환한다. 완료 주차의 무활동은 0, 미완료 주차는 빈 값이다. GENERAL 등 EVAL 외 행의 M-03 값은 비어 있다. 완결된 조회에서 같은 그룹의 `m03_meets_3days=true` 행 수를 전체 EVAL 행 수로 나누면 달성률이다. 목표는 50% 이상이다. 분모가 0일 때 비율은 산출하지 않는다.

## 그룹, 익명화 및 운영 설정

`role`의 USER와 ADMIN은 권한이다. `account_type`은 운영 통계 분류이며 권한을 변경하지 않는다. 신규 가입은 GENERAL이다. 마이그레이션은 명시적인 유형 이름만 이관하며 `test_cohort` 값은 보존한다. 사용자 요청으로 두 필드를 변경할 수 없다.

| 계정 유형 | 기본 집계 |
|---|---|
| GENERAL | 포함 |
| EVAL | 포함 |
| TEAM | 제외 |
| DEMO | 제외 |
| TESTER_NONKEEPER | 제외 |

운영자는 승인한 사용자 ID와 그룹을 바인딩하여 아래 SQL을 실행한다. 그룹명과 집계 날짜는 운영 설정이다. `BETA_2`와 위 CSV 조회 기간은 예시이며 평가 인터뷰 일정과 별개다.

```sql
UPDATE users SET account_type = 'EVAL' WHERE id = :approved_user_id AND status <> 'WITHDRAWN';
UPDATE users SET test_cohort = :group_name WHERE id = :approved_user_id AND account_type = 'EVAL' AND status <> 'WITHDRAWN';
SELECT id, account_type, test_cohort FROM users
WHERE account_type = 'EVAL' AND test_cohort = :group_name AND status <> 'WITHDRAWN';
```

- `user_key`는 내부 사용자 ID를 HMAC-SHA256으로 가명화한 `u_` 접두사와 64자리 16진수 값이다. 같은 비밀키에서는 두 CSV 사이에서 일관된다. 원본 사용자 ID, 닉네임, 이메일, 소셜 ID는 CSV 컬럼에 없다.
- 익명 및 탈퇴 익명화 이벤트의 `user_key`는 빈 값이다. 이미 연결이 해제된 이벤트는 과거 그룹을 복원할 수 없으므로, 그룹과 유형 필터가 없는 events에만 포함하며 user_key, account_type, cohort 모두 빈 값이다. metrics에는 포함하지 않는다. 기기·세션 ID의 보관 및 탈퇴 후 처리 정책은 별도 협의 사항이다.
- CSV의 쉼표, 따옴표, 개행을 이스케이프한다. 스프레드시트 수식으로 해석될 수 있는 값은 작은따옴표를 앞에 붙인다. 내보내기 로그에는 관리자 ID, 유형, 날짜 범위, 제외 계정 포함 여부를 기록한다.
- 애플리케이션 실행 환경에 32바이트 이상의 전용 `EXPORT_HMAC_SECRET`을 설정한다. 생성 예시는 `openssl rand -hex 32`이다. 실제 키는 배포 비밀 저장소에 관리한다. 키를 바꾸면 기존 CSV와 가명 키를 연결할 수 없다.

### 스키마 적용과 롤백

Flyway `V20261202000200`은 계정 유형, 플랫폼, 보정 여부를 추가하고 계정 유형·그룹 및 이벤트 사용자·발생 시각 인덱스를 생성한다. 기존 `test_cohort`와 이벤트 행은 보존한다. 유형 이름이 명확하지 않은 기존 그룹은 GENERAL 기본값을 유지하며 평가 참여 여부는 운영자가 지정한다. 적용 전 기존 DB를 백업하고, 앱을 이전 버전으로 되돌리는 경우에도 신규 컬럼을 삭제하지 않아야 보정 표시와 운영 분류를 보존할 수 있다. 이전 버전은 구버전의 CSV 필터·집계 정책을 적용하므로 버전 혼용 중 생성한 CSV는 생성 버전을 확인한다.

### 다운로드 실패와 임시 파일

서버는 DB 조회 결과를 로컬 임시 파일에 순차 기록하고, 파일 생성이 성공한 뒤에만 CSV 응답을 시작한다. 조회·파일 생성 실패는 500 JSON으로 응답한다. 전송 시작 후 연결이 끊기면 내려받은 바이트 수를 `Content-Length`와 비교해 누락을 확인할 수 있다. 임시 파일은 다운로드 종료 시 삭제한다. 내보내기 크기와 동시 다운로드 수에 따라 임시 디스크 사용량과 첫 응답까지 시간이 늘어날 수 있다. 프로세스 강제 종료 또는 삭제 실패로 남은 파일은 운영 환경의 임시 디렉터리 정리 대상이다.

## 검증

```bash
./gradlew test --no-daemon
./gradlew build --no-daemon
git diff --check
```

H2 MySQL 호환 모드의 통합 테스트는 Flyway 신규 설치·업그레이드, API-90 보정·회귀, API-91 권한·날짜·CSV·집계를 검증한다. MySQL 엔진을 검증할 때에는 기존 `EXPORT_TEST_MYSQL_URL`, `EXPORT_TEST_MYSQL_USER`, `EXPORT_TEST_MYSQL_PASSWORD` 설정으로 별도의 폐기 가능한 빈 MySQL 8.4 DB에서 `ExportApiIntegrationTest`를 실행한다. 운영 DB 연결을 사용하면 테스트 정리 과정에서 데이터가 삭제될 수 있다.
