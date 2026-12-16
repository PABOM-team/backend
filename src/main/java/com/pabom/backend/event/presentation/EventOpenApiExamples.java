package com.pabom.backend.event.presentation;

final class EventOpenApiExamples {

    static final String DESCRIPTION = """
            로그인한 사용자의 Bearer JWT가 필요합니다. 사용자 ID는 인증 주체로 결정합니다.
            배치당 1~50건, 본문 최대 65,536바이트, 기기·세션 각각 기본 분당 60회입니다.
            deviceId, sessionId, eventId는 UUID입니다. appVersion, screenId, platform(IOS/ANDROID)은 선택입니다.
            occurredAt은 오프셋을 포함한 ISO-8601입니다. 서버 수신 시각과의 차이가 24시간을 초과하면
            occurred_at을 서버 수신 시각으로 저장하고 clock_skew=true를 기록합니다.
            props 객체의 미허용 키는 제거합니다. 객체가 아닌 값은 INVALID_PROPS입니다.

            | 코드 | 이벤트 | 수집 기준 |
            |---|---|---|
            | EV-04 | pet_registration_started | 등록 화면 최초 진입. entry는 WELCOME, PETS_EMPTY, PETS_LIST, HANDOVER 또는 UNKNOWN |
            | EV-08 | today_viewed | 오늘 화면 최초 데이터 렌더링. due_count, overdue_count, done_count, view_date만 저장하며 잘못되거나 누락된 값은 null |
            | EV-10 | task_completed | 루틴 완료 성공 시 서버가 수집 |
            | EV-12 | record_created_manual | 직접 기록 추가 성공 시 서버가 수집 |

            단순 새로고침·다른 날짜 조회에서는 EV-08을 보내지 않습니다. 재전송은 기존 eventId를 사용합니다.
            비활성·미등록·SERVER 이벤트는 UNKNOWN_EVENT로 항목별 거절합니다.
            이벤트 전송 실패와 정상 앱 기능은 독립적으로 처리합니다.
            """;

    static final String REQUEST = """
            {
              "deviceId":"550e8400-e29b-41d4-a716-446655440001",
              "sessionId":"550e8400-e29b-41d4-a716-446655440002",
              "appVersion":"1.0.0",
              "platform":"IOS",
              "events":[
                {"eventId":"550e8400-e29b-41d4-a716-446655440003","name":"pet_registration_started",
                 "occurredAt":"2026-11-29T17:30:00+09:00","props":{"entry":"PETS_LIST"}},
                {"eventId":"550e8400-e29b-41d4-a716-446655440004","name":"today_viewed",
                 "occurredAt":"2026-11-29T17:32:22+09:00","screenId":"SCR-H01",
                 "props":{"due_count":3,"overdue_count":0,"done_count":1,"view_date":"2026-11-29"}}
              ]
            }
            """;

    private static final String META = """
            "meta":{"timestamp":"2026-11-29T08:32:23","path":"/api/v1/events"}}
            """;
    private static final String SUCCESS_START = """
            {"resultType":"SUCCESS","success":{"data":
            """;
    private static final String SUCCESS_END = "},\"error\":null," + META;
    private static final String FAIL_START = """
            {"resultType":"FAIL","success":null,"error":
            """;

    static final String SUCCESS = SUCCESS_START + """
            {"accepted":2,"duplicated":0,"rejected":[]}
            """ + SUCCESS_END;
    static final String DUPLICATED = SUCCESS_START + """
            {"accepted":1,"duplicated":1,"rejected":[]}
            """ + SUCCESS_END;
    static final String PARTIAL = SUCCESS_START + """
            {"accepted":1,"duplicated":1,"rejected":[
              {"eventId":"550e8400-e29b-41d4-a716-446655440005","reason":"UNKNOWN_EVENT"},
              {"eventId":"550e8400-e29b-41d4-a716-446655440006","reason":"INVALID_PROPS"}
            ]}
            """ + SUCCESS_END;
    static final String REJECTED = SUCCESS_START + """
            {"accepted":0,"duplicated":0,"rejected":[
              {"eventId":"550e8400-e29b-41d4-a716-446655440005","reason":"UNKNOWN_EVENT"}
            ]}
            """ + SUCCESS_END;
    static final String INVALID = FAIL_START + """
            {"code":"VALIDATION_FAILED","message":"요청값이 누락되었거나 올바르지 않습니다.","details":null},
            """ + META;
    static final String TOO_LARGE = FAIL_START + """
            {"code":"EVENT_BATCH_TOO_LARGE","message":"이벤트 전송 허용 크기를 초과했습니다.","details":null},
            """ + META;
    static final String RATE_LIMIT = FAIL_START + """
            {"code":"RATE_LIMITED","message":"이벤트 전송 요청이 너무 많습니다.","details":null},
            """ + META;

    static final String AUTH_REQUIRED = FAIL_START + """
            {"code":"AUTH_REQUIRED","message":"인증이 필요합니다.","details":null},
            """ + META;
    static final String TOKEN_INVALID = FAIL_START + """
            {"code":"TOKEN_INVALID","message":"Access Token이 유효하지 않습니다.","details":null},
            """ + META;
    static final String TOKEN_EXPIRED = FAIL_START + """
            {"code":"TOKEN_EXPIRED","message":"Access Token이 만료되었습니다.","details":null},
            """ + META;
    static final String USER_WITHDRAWN = FAIL_START + """
            {"code":"USER_WITHDRAWN","message":"탈퇴한 사용자입니다.","details":null},
            """ + META;
    private EventOpenApiExamples() {
    }
}
