# 사용자 행동 이벤트 수집 및 성과 지표 관리

## 데이터 흐름

앱은 화면 이동과 사용자 행동을 API-90으로 전송한다. 서버는 실제 업무 변경이 성공할 때 같은 트랜잭션에서 SERVER 이벤트를 기록한다. 두 경로 모두 `events`를 사용한다. API-91은 ADMIN 요청을 확인한 후 저장된 이벤트 또는 사용자별 관찰 지표의 CSV를 생성하고 다운로드로 전송한다.

## 이벤트 정의

신규 저장은 CLIENT EV-04·EV-08과 SERVER EV-10·EV-12의 4개다. 기존 24개 정의와 이미 저장한 행은 보존한다. 속성은 선택이다. 활성 CLIENT 이벤트의 허용되지 않은 속성은 `INVALID_PROPS`다.

| ID | 이벤트 | 주체 | 발생 조건 | 속성 | 신규 저장 |
|---|---|---|---|---|---|
| EV-01 | `page_viewed` | CLIENT | 화면 진입 | `screen_id`, `referrer_screen` | 비활성 |
| EV-02 | `login_succeeded` | SERVER | OAuth 로그인 성공 | `is_new_user` | 비활성 |
| EV-03 | `signup_completed` | SERVER | 약관 동의로 가입 완료 | `marketing_opt_in` | 비활성 |
| EV-04 | `pet_registration_started` | CLIENT | 개체 등록 첫 화면 진입 | `entry`는 `welcome`, `pets`, `handover`, `today_empty` | 활성 |
| EV-05 | `pet_registered` | SERVER | 개체 등록 성공 | `species_code`, `stage_certainty`, `has_photo`. `acquisition_type` 미수집 | 비활성 |
| EV-06 | `routine_reviewed` | CLIENT | 등록 직후 일정 확인 | `changed_count` | 비활성 |
| EV-07 | `routine_modified` | SERVER | 일정 주기 또는 활성 상태 변경 | `item_code`, 제공된 `reason_code`. `change_type` 미수집 | 비활성 |
| EV-08 | `today_viewed` | CLIENT | 오늘 할 일 표시 완료 | `due_count`, `overdue_count`, `done_count`, `report_count` | 활성 |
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

`POST /api/v1/events`에 `application/json`으로 전송한다. Bearer 인증은 선택이다. 유효한 인증 주체가 없으면 익명으로 처리한다. `deviceId`와 `sessionId`는 UUID이며, 이벤트마다 별도 UUID `eventId`를 생성한다. `occurredAt`은 오프셋이 있는 ISO-8601 형식이다.

```json
{
  "deviceId": "550e8400-e29b-41d4-a716-446655440001",
  "sessionId": "550e8400-e29b-41d4-a716-446655440002",
  "appVersion": "1.0.0",
  "events": [
    {
      "eventId": "550e8400-e29b-41d4-a716-446655440003",
      "name": "today_viewed",
      "occurredAt": "2026-11-16T09:00:00+09:00",
      "screenId": "SCR-H01",
      "props": {"due_count": 3}
    }
  ]
}
```

`202 Accepted` 예시

```json
{
  "resultType": "SUCCESS",
  "success": {"data": {"accepted": 1, "duplicated": 0, "rejected": []}},
  "error": null,
  "meta": {"timestamp": "2026-11-16T00:00:01", "path": "/api/v1/events"}
}
```

- 배치당 1~50건, 실제 본문 기본 최대 65,536바이트, 기기와 세션 각각 기본 분당 60회 제한을 적용한다. 구조 검증은 `400 VALIDATION_FAILED`, 크기 초과는 `413 EVENT_BATCH_TOO_LARGE`, 요청 횟수 초과는 `429 RATE_LIMITED`다.
- 활성 CLIENT 이벤트의 속성에 대해 허용 키·타입을 검증한다. 화면 코드는 `SCR-*`, 관리 항목 코드는 기존 카탈로그 값을 사용한다. 카운트는 0 이상 정수다. 시각은 수신 기준 과거 7일~미래 5분 범위를 포함한다.
- 개별 거절 사유는 `UNKNOWN_EVENT`, `INVALID_PROPS`, `OUT_OF_RANGE`다. 비활성, 미등록 또는 SERVER 이벤트는 `UNKNOWN_EVENT`로 거절하며 함께 들어온 유효한 CLIENT 이벤트는 처리한다. 배치 구조가 유효하면 전부 거절된 경우도 202다. `accepted + duplicated + rejected.length`는 요청 항목 수와 같다.
- 202와 함께 `UNKNOWN_EVENT`로 거절된 항목은 전송 큐에서 종료한다. 이후 같은 ID로 비활성 이벤트를 다시 보내도 저장되지 않는다.
- 네트워크 오류로 동일 행동을 재전송할 때 같은 `eventId`를 사용한다. 정상 처리한 UUID는 DB UNIQUE로 재저장을 막는다. EV-08을 날짜나 카운트 변경으로 다시 수집할 때는 새 행동에 새 UUID를 부여한다.
- 이름·메모·토큰·인계 코드·URL 같은 자유 입력은 이벤트 속성으로 보내지 않는다. 서버는 요청·속성 원문을 로그에 기록하지 않는다.

## 기록 수행 시간과 SERVER 트랜잭션

API-41 `POST /api/v1/routines/{routineId}/complete`의 `durationMs`는 기록 시작부터 저장 버튼 클릭까지 FE가 측정한 시간이다. 0 이상 정수를 밀리초 단위로 보내며 `Long` 범위를 따른다. 같은 `clientRequestId`에서 시간만 바뀌면 최초 결과와 이벤트를 유지한다.

API-51 `POST /api/v1/records`는 기존 `uxDurationMs`를 사용한다. 허용 범위는 0~600,000ms다. FE와 측정 시작·종료 기준을 합의한 뒤 동일한 기준으로 값을 수집한다. 이 값은 기존 요청 해시에 포함되므로 재시도에는 최초 값을 유지한다. 같은 `clientRequestId`에서 값만 변경하면 `409 CLIENT_REQUEST_ID_REUSED`다.

두 API는 전달된 0ms를 보존하고 `null`·생략 시 `duration_ms`를 생략한다. 서버 응답 시간은 대입하지 않는다. 할 일 완료와 직접 기록 성공에 한해 `ServerEventRecorder`가 업무와 같은 트랜잭션에서 EV-10·EV-12를 저장한다. 로그인·가입·개체 등록·일정 변경·미루기·기록 정정 등의 기존 업무는 정상 처리되며 비활성 이벤트 저장만 건너뛴다. 업무 실패나 롤백은 성공 이벤트도 취소한다. 기존 멱등 응답 경로는 이벤트를 추가하지 않는다.

## 저장 구조

| 컬럼 | 의미 |
|---|---|
| `id` | 내부 정렬용 PK |
| `event_uid` | 고유 UUID. CLIENT는 요청 UUID, SERVER는 생성 UUID |
| `event_code`, `event_name`, `source` | 이벤트 코드·이름·CLIENT/SERVER |
| `user_id` | 연결된 사용자 FK. 비로그인과 탈퇴 익명화 이벤트는 NULL |
| `device_id`, `session_id`, `screen_id`, `app_version` | 선택 클라이언트 메타데이터 |
| `props_json` | 선택 이벤트 속성 JSON |
| `occurred_at`, `received_at` | 발생 시각과 서버 수신 시각. DB는 UTC 기준 |
| `is_new_user` | EV-02의 기존 컬럼. 로그인 속성에도 같은 값을 보존 |

## API-91 관리자 CSV 다운로드

`GET /api/v1/admin/exports/{type}`에 ADMIN 사용자의 Bearer 토큰을 보낸다. `type`은 `events` 또는 `metrics`다. `from`과 `to`는 KST 기준 `yyyy-MM-dd`이며 양 끝을 포함해 최대 62일이다. `cohort`는 선택 그룹 필터, `includeExcluded`는 기본 `false`다.

```bash
curl --fail-with-body -H "Authorization: Bearer ${ADMIN_ACCESS_TOKEN}" \
  'http://localhost:8080/api/v1/admin/exports/events?from=2026-11-01&to=2026-11-29' \
  -o pabom_events_2026-11-01_2026-11-29.csv

curl --fail-with-body -H "Authorization: Bearer ${ADMIN_ACCESS_TOKEN}" \
  'http://localhost:8080/api/v1/admin/exports/metrics?from=2026-11-16&to=2026-11-29&cohort=UT1' \
  -o pabom_metrics_2026-11-16_2026-11-29.csv
```

성공은 200, `text/csv; charset=UTF-8`, UTF-8 BOM, `Content-Disposition: attachment; filename=pabom_{type}_{from}_{to}.csv`다. `Content-Length`에는 CSV의 전체 바이트 수를 담는다. 데이터가 없으면 BOM과 헤더만 반환한다. 응답 확정 전 실패는 공통 JSON이며 401 `AUTH_REQUIRED`, 403 `FORBIDDEN`, 400 `EXPORT_TYPE_INVALID` 또는 `VALIDATION_FAILED`, 422 `DATE_RANGE_INVALID`를 사용한다. 가명 키 설정이 유효하지 않으면 500 `INTERNAL_SERVER_ERROR`다.

### events CSV

기간 조건에 맞으면 과거에 저장된 비활성 이벤트도 다운로드에 포함된다.

```csv
event_uid,event_name,source,user_key,device_id,session_id,screen_id,props_json,occurred_at_kst,received_at_kst
550e8400-e29b-41d4-a716-446655440003,today_viewed,CLIENT,u_example,550e8400-e29b-41d4-a716-446655440001,550e8400-e29b-41d4-a716-446655440002,SCR-H01,"{""due_count"":3}",2026-11-16T09:00:00+09:00,2026-11-16T09:00:01+09:00
```

이벤트 UUID·이름·수집 주체, 사용자 가명 키, 클라이언트 기기·세션·화면 코드, 속성 JSON, 발생·수신 시각 순서다. 속성이 없으면 유효한 JSON 리터럴 `null`을 출력한다. 발생 시각과 내부 ID 오름차순이며 시각은 ISO-8601 KST 오프셋을 포함한다.

### metrics CSV

M-01~M-03은 기존부터 EV-04·EV-08·EV-10·EV-12를 기반으로 계산한다. 과거 EV-13의 `history_viewed_count`와 CSV 헤더는 호환성을 위해 유지한다.

```csv
user_key,cohort,m01_seconds,m01_within_180s,m02_median_ms,m02_count,m02_within_10s_ratio,m03_active_days_w1,m03_active_days_w2,m03_meets_3days,history_viewed_count
u_example,UT1,142,true,6100,20,0.9,4,3,,8
```

| 지표 | 구현과 임시 집계 기준 |
|---|---|
| M-01 첫 일정 설정 | 같은 사용자에 연결된 기간 내 EV-04가 하나일 때, 그 뒤 첫 EV-08 중 `due_count >= 1`까지의 초와 180초 이하 여부를 출력한다. 반복 시도, 연결 없는 익명 이벤트, 누락된 짝은 계산하지 않는다. 목표는 참여자 80% 이상이 3분 이내 완료다. |
| M-02 기록 수고 | SERVER EV-10·EV-12의 유효한 0 이상 정수 `duration_ms`만 사용한다. 중앙값, 표본 수, 10,000ms 이하 비율을 출력하며 비율은 반올림해 소수점 이하 최대 6자리로 출력한다. 표본이 없으면 개수만 0이고 중앙값·비율은 빈 값이다. EV-09와 EV-10의 시간 차는 매칭 정책 확정 후 검토한다. |
| M-03 반복 사용 | SERVER EV-10·EV-12가 발생한 KST 날짜를 주차별로 중복 제거한다. 임시로 요청 시작일부터 7일씩 처음 두 주를 사용하고 조회 범위에 완전히 포함된 주만 출력한다. 달성 여부 `m03_meets_3days`는 빈 값이다. 목표는 주 3일 이상 사용한 참여자 50% 이상이다. |
| M-04 다시 찾기 | CLIENT EV-13의 발생 횟수만 `history_viewed_count`에 출력한다. EV-14는 events CSV에서 확인한다. 관찰 기반 성공률은 집계하지 않는다. |
| M-05 인계 카드 | EV-23을 연결한 뒤 지표 범위를 검토한다. 현재 metrics CSV에 포함되지 않는다. |

공식 참여자 선정 기준이 정해지기 전에는 기간 내 연결된 이벤트가 있는 비탈퇴 사용자를 임시 대상으로 삼아 한 사람당 한 행을 출력한다. 이벤트가 없는 참여자를 포함하는 공식 목표 달성률은 이 결과만으로 계산할 수 없다.

## 그룹, 익명화 및 운영 설정

- `users.test_cohort`는 nullable 운영 그룹이며 ADMIN 역할과 별개다. 마이그레이션은 기존 사용자의 그룹을 지정하지 않는다. `includeExcluded=false`에서 현재 TEAM과 DEMO를 제외한다. 그룹 필터를 지정하면 현재 해당 그룹에 연결된 이벤트만 포함한다.
- `user_key`는 내부 사용자 ID를 HMAC-SHA256으로 가명화한 `u_` 접두사와 64자리 16진수 값이다. 같은 비밀키에서는 두 CSV 사이에서 일관된다. 원본 사용자 ID, 닉네임, 이메일, 소셜 ID는 CSV 컬럼에 없다.
- 익명 및 탈퇴 익명화 이벤트의 `user_key`는 빈 값이다. 이미 연결이 해제된 이벤트는 과거 그룹을 복원할 수 없으므로, 그룹 필터 없이 events를 조회할 때 익명 이벤트로 포함될 수 있다. 기기·세션 ID의 보관 및 탈퇴 후 처리 정책은 별도 협의 사항이다.
- CSV의 쉼표, 따옴표, 개행을 이스케이프한다. 스프레드시트 수식으로 해석될 수 있는 값은 작은따옴표를 앞에 붙인다. 내보내기 로그에는 관리자 ID, 유형, 날짜 범위, 제외 계정 포함 여부를 기록한다.
- 애플리케이션 실행 환경에 32바이트 이상의 전용 `EXPORT_HMAC_SECRET`을 설정한다. 생성 예시는 `openssl rand -hex 32`이다. 실제 키는 배포 비밀 저장소에 관리한다. 키를 바꾸면 기존 CSV와 가명 키를 연결할 수 없다.

### 다운로드 실패와 임시 파일

서버는 DB 조회 결과를 로컬 임시 파일에 순차 기록하고, 파일 생성이 성공한 뒤에만 CSV 응답을 시작한다. 조회·파일 생성 실패는 500 JSON으로 응답한다. 전송 시작 후 연결이 끊기면 내려받은 바이트 수를 `Content-Length`와 비교해 누락을 확인할 수 있다. 임시 파일은 다운로드 종료 시 삭제한다. 내보내기 크기와 동시 다운로드 수에 따라 임시 디스크 사용량과 첫 응답까지 시간이 늘어날 수 있다. 프로세스 강제 종료 또는 삭제 실패로 남은 파일은 운영 환경의 임시 디렉터리 정리 대상이다.

## 검증과 남은 정책

```bash
./gradlew test --no-daemon
./gradlew clean build --no-daemon
git diff --check
```

통합 테스트는 H2 MySQL 호환 모드에서 Flyway, API-90 회귀와 API-91의 권한·날짜·CSV·집계를 검증한다. 실제 MySQL 엔진 검증은 별도로 수행한다.

BR-33에서 반복 등록 매칭, 익명→로그인 연결, EV-09→EV-10 매칭, M-02 측정 구간, 사용자별 테스트 시작일·주차, 두 주의 달성 판정 및 참여자 선정 기준을 확정해야 한다. 이벤트 재활성화가 승인되면 `EventCollectionPolicy`의 허용 목록을 수정하고 CLIENT/SERVER 경로의 저장·중복·롤백 테스트를 갱신한다. SERVER 이벤트는 성공한 업무 트랜잭션의 호출이 필요하다.

EV-04의 대문자 entry 제안, EV-08의 `view_date` 추가와 `report_count` 제외, platform, 로그인 필수, clock_skew는 확정 전까지 기존 계약을 사용한다. 값을 생략하면 속성에 임의로 0을 채우지 않는다. 직접 기록의 `backdated`는 KST 서비스 날짜가 저장일보다 앞선 경우다. 1시간 기준, API-41과 API-51의 소요 시간 상한 통일 및 범위 초과값의 지표 제외 정책도 확정이 필요하다. `account_type` 적용과 기존 사용자 이관은 계정 매핑 및 지표 포함 기준 승인 이후 진행한다.
