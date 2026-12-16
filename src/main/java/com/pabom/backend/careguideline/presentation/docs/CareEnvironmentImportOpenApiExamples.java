package com.pabom.backend.careguideline.presentation.docs;

final class CareEnvironmentImportOpenApiExamples {
    private static final String META = """
            ,"meta":{"timestamp":"2026-10-31T06:00:00","path":"/api/v1/admin/care-standards/environments/import"}}
            """;
    private static final String SUCCESS = """
            {"resultType":"SUCCESS","success":{"data":
            """;
    private static final String SUCCESS_END = "},\"error\":null" + META;
    private static final String FAILURE = """
            {"resultType":"FAIL","success":null,"error":
            """;

    static final String DRY_RUN = SUCCESS + """
            {"versionLabel":"1.2","mode":"DRY_RUN","valid":true,"persisted":false,"environmentsCount":17}
            """ + SUCCESS_END;
    static final String COMMIT = SUCCESS + """
            {"versionLabel":"1.2","mode":"COMMIT","valid":true,"persisted":true,"environmentsCount":17}
            """ + SUCCESS_END;

    static final String CSV_INVALID = FAILURE + """
            {"code":"GUIDELINE_IMPORT_INVALID","message":"가이드라인 CSV 검증에 실패했습니다.",
             "details":{"counts":{"stages":0,"items":0,"standards":0,"stageThresholds":0,"descriptions":0,"environments":16},
                        "errors":[{"file":"environments.csv","row":2,"column":"guideline_version","code":"INVALID_VALUE",
                                   "message":"요청 versionLabel과 일치해야 합니다."}]}}
            """ + META;
    static final String INVALID_REQUEST = FAILURE + """
            {"code":"VALIDATION_FAILED","message":"요청값이 누락되었거나 올바르지 않습니다.",
             "details":{"field":"environments","message":"필수 요청 값입니다."}}
            """ + META;
    static final String AUTH_REQUIRED = FAILURE + """
            {"code":"AUTH_REQUIRED","message":"인증이 필요합니다.","details":null}
            """ + META;
    static final String TOKEN_EXPIRED = FAILURE + """
            {"code":"TOKEN_EXPIRED","message":"Access Token이 만료되었습니다.","details":null}
            """ + META;
    static final String TOKEN_INVALID = FAILURE + """
            {"code":"TOKEN_INVALID","message":"Access Token이 유효하지 않습니다.","details":null}
            """ + META;
    static final String USER_WITHDRAWN = FAILURE + """
            {"code":"USER_WITHDRAWN","message":"탈퇴한 사용자입니다.","details":null}
            """ + META;
    static final String ADMIN_REQUIRED = FAILURE + """
            {"code":"ADMIN_REQUIRED","message":"관리자 권한이 필요합니다.","details":null}
            """ + META;
    static final String VERSION_NOT_FOUND = FAILURE + """
            {"code":"GUIDELINE_VERSION_NOT_FOUND","message":"가이드라인 버전을 찾을 수 없습니다.","details":null}
            """ + META;
    static final String VERSION_NOT_PUBLISHED = FAILURE + """
            {"code":"GUIDELINE_VERSION_NOT_PUBLISHED","message":"게시된 가이드라인에만 환경 기준표를 적재할 수 있습니다.","details":null}
            """ + META;
    static final String ALREADY_IMPORTED = FAILURE + """
            {"code":"ENVIRONMENT_STANDARDS_ALREADY_IMPORTED","message":"해당 가이드라인 버전에 환경 기준표가 이미 등록되어 있습니다.","details":null}
            """ + META;
    static final String FILE_TOO_LARGE = FAILURE + """
            {"code":"FILE_TOO_LARGE","message":"파일 크기가 허용 범위를 초과했습니다.","details":null}
            """ + META;

    private CareEnvironmentImportOpenApiExamples() {}
}
