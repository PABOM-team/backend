package com.pabom.backend.event.presentation;

final class EventOpenApiExamples {

    static final String DESCRIPTION = """
            인증은 선택입니다. 유효한 Bearer 토큰으로 인증된 경우 사용자와 연결합니다.
            최대 50개, 본문 최대 65,536바이트가 기본값입니다. deviceId와 sessionId는 각각 기본 분당 60회입니다.
            occurredAt은 오프셋이 있는 ISO-8601 날짜와 시간으로, 수신 시각 기준 과거 7일부터 미래 5분까지 허용합니다.
            props는 선택입니다. 활성 CLIENT 이벤트에 허용하지 않는 속성을 보내면 INVALID_PROPS로 거절합니다.

            | 코드 | 이벤트 | 수집 주체와 속성 |
            |---|---|---|
            | EV-04 | pet_registration_started | CLIENT · entry (welcome, pets, handover, today_empty) |
            | EV-08 | today_viewed | CLIENT · due_count, overdue_count, done_count, report_count (0 이상 정수) |

            | EV-10 | task_completed | SERVER · API-41의 할 일 완료 성공 시 |
            | EV-12 | record_created_manual | SERVER · API-51의 직접 기록 생성 성공 시 |

            이 API는 EV-04와 EV-08만 저장합니다. 비활성 이벤트, 미등록 이벤트, 모든 SERVER 이벤트는
            UNKNOWN_EVENT로 항목별 거절하며 같은 묶음의 유효한 이벤트는 처리합니다. 발생 시각 범위 밖은 OUT_OF_RANGE입니다.
            """;

    static final String REQUEST = """
            {
              "deviceId":"550e8400-e29b-41d4-a716-446655440001",
              "sessionId":"550e8400-e29b-41d4-a716-446655440002",
              "appVersion":"1.0.0",
              "events":[
                {"eventId":"550e8400-e29b-41d4-a716-446655440003","name":"pet_registration_started",
                 "occurredAt":"2026-11-29T17:30:00+09:00","props":{"entry":"pets"}},
                {"eventId":"550e8400-e29b-41d4-a716-446655440004","name":"today_viewed",
                 "occurredAt":"2026-11-29T17:32:22+09:00","screenId":"SCR-H01",
                 "props":{"due_count":3,"overdue_count":0,"done_count":1,"report_count":0}}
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
              {"eventId":"550e8400-e29b-41d4-a716-446655440006","reason":"INVALID_PROPS"},
              {"eventId":"550e8400-e29b-41d4-a716-446655440007","reason":"OUT_OF_RANGE"}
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

    private EventOpenApiExamples() {
    }
}
