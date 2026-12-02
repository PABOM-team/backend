package com.pabom.backend.event.export.presentation;

import com.pabom.backend.event.export.application.ExportService;

final class ExportOpenApiExamples {

    static final String EVENTS = ExportService.EVENTS_HEADER + "\n" + """
            550e8400-e29b-41d4-a716-446655440003,pet_registration_started,CLIENT,u_example,550e8400-e29b-41d4-a716-446655440001,550e8400-e29b-41d4-a716-446655440002,SCR-H01,"{""entry"":""PETS_LIST""}",2026-11-16T09:30:00+09:00,2026-11-16T09:30:01+09:00,EVAL,BETA_2,IOS,false
            """;
    static final String METRICS = ExportService.METRICS_HEADER + "\n" + """
            u_example,BETA_2,142,true,6100,20,0.9,4,3,true,8,EVAL
            """;
    private static final String FAIL = """
            {"resultType":"FAIL","success":null,"error":
            """;
    private static final String META = """
            "meta":{"timestamp":"2026-11-29T08:32:23","path":"/api/v1/admin/exports/events"}}
            """;
    static final String INVALID = FAIL + """
            {"code":"VALIDATION_FAILED","message":"요청값이 누락되었거나 올바르지 않습니다.","details":null},
            """ + META;
    static final String INVALID_TYPE = FAIL + """
            {"code":"EXPORT_TYPE_INVALID","message":"지원하지 않는 내보내기 유형입니다.","details":null},
            "meta":{"timestamp":"2026-11-29T08:32:23","path":"/api/v1/admin/exports/unknown"}}
            """;
    static final String INVALID_RANGE = FAIL + """
            {"code":"DATE_RANGE_INVALID","message":"조회 기간은 시작일과 종료일을 포함해 최대 62일입니다.","details":null},
            """ + META;
    static final String FORBIDDEN = FAIL + """
            {"code":"FORBIDDEN","message":"관리자 권한이 필요합니다.","details":null},
            """ + META;
    static final String AUTH_REQUIRED = FAIL + """
            {"code":"AUTH_REQUIRED","message":"인증이 필요합니다.","details":null},
            """ + META;
    static final String INTERNAL = FAIL + """
            {"code":"INTERNAL_SERVER_ERROR","message":"서버 내부 오류가 발생했습니다.","details":null},
            """ + META;

    private ExportOpenApiExamples() {}
}
