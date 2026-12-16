package com.pabom.backend.handover.presentation.docs;

final class HandoverOpenApiExamples {
    static final String CODE = "Xk7mPq2RtYzA";
    private static final String BASE = "/api/v1/handover-cards";
    private static final String SUCCESS = "{\"resultType\":\"SUCCESS\",\"success\":{\"data\":";
    private static final String SUCCESS_END = "},\"error\":null,";
    private static final String ERROR = "{\"resultType\":\"FAIL\",\"success\":null,\"error\":{\"code\":\"";
    private static final String MESSAGE = "\",\"message\":\"";
    private static final String ERROR_END = "\",\"details\":null},";
    private static final String META = "\"meta\":{\"timestamp\":\"2026-12-08T09:00:00\",\"path\":\"";
    static final String COLLECTION_META = META + BASE + "\"}}";
    static final String CARD_META = META + BASE + "/" + CODE + "\"}}";
    static final String ACCEPT_META = META + BASE + "/" + CODE + "/accept\"}}";

    private HandoverOpenApiExamples() {}

    static final String CREATE = """
            {"clientRequestId":"550e8400-e29b-41d4-a716-446655440000","petId":12,"handoverDate":"2026-12-08",
            "share":{"routines":true,"recordDays":14,"photoIds":[101]},"shareSenderNickname":true,"consentAgreed":true}
            """;

    static final String CREATE_NO_HISTORY = """
            {"clientRequestId":"550e8400-e29b-41d4-a716-446655440000","petId":12,"handoverDate":"2026-12-08",
            "share":{"routines":true,"recordDays":0,"photoIds":[]},"shareSenderNickname":false,"consentAgreed":true}
            """;

    static final String ACCEPT = """
            {"clientRequestId":"550e8400-e29b-41d4-a716-446655440001","name":"모찌","hatchedOn":"2026-04-10",
            "stageCertainty":"CONFIRMED","lifeStageId":2,"acquiredOn":"2026-12-08","importRoutines":true}
            """;

    static final String CREATED = SUCCESS + """
            {"code":"Xk7mPq2RtYzA","url":"https://dev.pabom.app/h/Xk7mPq2RtYzA","status":"ACTIVE",
            "expiresAt":"2026-12-15T18:00:00+09:00",
            "snapshotPreview":{"routinesCount":1,"historyCount":1,"hasPhoto":true,"photoCount":1}}
            """ + SUCCESS_END + COLLECTION_META;

    static final String CREATED_EMPTY_HISTORY = SUCCESS + """
            {"code":"Xk7mPq2RtYzA","url":"https://dev.pabom.app/h/Xk7mPq2RtYzA","status":"ACTIVE",
            "expiresAt":"2026-12-15T18:00:00+09:00",
            "snapshotPreview":{"routinesCount":0,"historyCount":0,"hasPhoto":false,"photoCount":0}}
            """ + SUCCESS_END + COLLECTION_META;

    static final String PREVIEW = SUCCESS + """
            {"code":"Xk7mPq2RtYzA","status":"ACTIVE","expiresAt":"2026-12-15T18:00:00+09:00",
            "handoverDate":"2026-12-08","senderNickname":"유나",
            "pet":{"name":"모찌","species":{"id":1,"commonName":"크레스티드 게코"},"morph":"달마시안",
            "hatchedOn":"2026-04-10","lifeStage":{"id":2,"name":"준성체","certainty":"CONFIRMED"},"sex":"UNKNOWN"},
            "photo":{"url":"https://example.com/signed-representative"},
            "routines":[{"itemName":"급여","intervalDays":1,"intervalText":"매일","reviewLabel":null,"versionLabel":null}],
            "recordDays":14,"historyCount":1,"history":[{"date":"2026-12-07","occurredAt":"2026-12-07T20:00:00+09:00",
            "itemName":"급여","outcome":"DONE","feedingOutcome":null,"valueNum":null,"unit":null}],
            "photos":[{"photoId":101,"url":"https://example.com/signed-album"}],
            "canAccept":false,"cannotAcceptReason":"LOGIN_REQUIRED"}
            """ + SUCCESS_END + CARD_META;

    static final String PREVIEW_SIGNED_IN = SUCCESS + """
            {"code":"Xk7mPq2RtYzA","status":"ACTIVE","expiresAt":"2026-12-15T18:00:00+09:00",
            "handoverDate":"2026-12-08","senderNickname":"유나",
            "pet":{"name":"모찌","species":{"id":1,"commonName":"크레스티드 게코"},"morph":"달마시안",
            "hatchedOn":"2026-04-10","lifeStage":{"id":2,"name":"준성체","certainty":"CONFIRMED"},"sex":"UNKNOWN"},
            "photo":{"url":"https://example.com/signed-representative"},
            "routines":[{"itemName":"급여","intervalDays":1,"intervalText":"매일","reviewLabel":null,"versionLabel":null}],
            "recordDays":14,"historyCount":1,"history":[{"date":"2026-12-07","occurredAt":"2026-12-07T20:00:00+09:00",
            "itemName":"급여","outcome":"DONE","feedingOutcome":null,"valueNum":null,"unit":null}],
            "photos":[{"photoId":101,"url":"https://example.com/signed-album"}],
            "canAccept":true,"cannotAcceptReason":null}
            """ + SUCCESS_END + CARD_META;

    static final String PREVIEW_PRIVATE = SUCCESS + """
            {"code":"Xk7mPq2RtYzA","status":"ACTIVE","expiresAt":"2026-12-15T18:00:00+09:00",
            "handoverDate":"2026-12-08","senderNickname":null,
            "pet":{"name":"모찌","species":{"id":1,"commonName":"크레스티드 게코"},"morph":"달마시안",
            "hatchedOn":"2026-04-10","lifeStage":{"id":2,"name":"준성체","certainty":"CONFIRMED"},"sex":"UNKNOWN"},
            "photo":null,
            "routines":null,
            "recordDays":14,"historyCount":1,"history":[{"date":"2026-12-07","occurredAt":"2026-12-07T20:00:00+09:00",
            "itemName":"급여","outcome":"DONE","feedingOutcome":null,"valueNum":null,"unit":null}],
            "photos":[],
            "canAccept":true,"cannotAcceptReason":null}
            """ + SUCCESS_END + CARD_META;

    static final String PREVIEW_NO_HISTORY = SUCCESS + """
            {"code":"Xk7mPq2RtYzA","status":"ACTIVE","expiresAt":"2026-12-15T18:00:00+09:00",
            "handoverDate":"2026-12-08","senderNickname":null,
            "pet":{"name":"모찌","species":{"id":1,"commonName":"크레스티드 게코"},"morph":"달마시안",
            "hatchedOn":"2026-04-10","lifeStage":{"id":2,"name":"준성체","certainty":"CONFIRMED"},"sex":"UNKNOWN"},
            "photo":null,"routines":[],"recordDays":0,"historyCount":0,"history":[],"photos":[],
            "canAccept":false,"cannotAcceptReason":"LOGIN_REQUIRED"}
            """ + SUCCESS_END + CARD_META;

    static final String PREVIEW_SELF = SUCCESS + """
            {"code":"Xk7mPq2RtYzA","status":"ACTIVE","expiresAt":"2026-12-15T18:00:00+09:00",
            "handoverDate":"2026-12-08","senderNickname":"유나",
            "pet":{"name":"모찌","species":{"id":1,"commonName":"크레스티드 게코"},"morph":"달마시안",
            "hatchedOn":"2026-04-10","lifeStage":{"id":2,"name":"준성체","certainty":"CONFIRMED"},"sex":"UNKNOWN"},
            "photo":{"url":"https://example.com/signed-representative"},
            "routines":[{"itemName":"급여","intervalDays":1,"intervalText":"매일","reviewLabel":null,"versionLabel":null}],
            "recordDays":14,"historyCount":1,"history":[{"date":"2026-12-07","occurredAt":"2026-12-07T20:00:00+09:00",
            "itemName":"급여","outcome":"DONE","feedingOutcome":null,"valueNum":null,"unit":null}],
            "photos":[{"photoId":101,"url":"https://example.com/signed-album"}],
            "canAccept":false,"cannotAcceptReason":"SELF"}
            """ + SUCCESS_END + CARD_META;

    static final String INACTIVE = SUCCESS + """
            {"code":"Xk7mPq2RtYzA","status":"EXPIRED","expiresAt":"2026-12-15T18:00:00+09:00",
            "canAccept":false,"cannotAcceptReason":"NOT_ACTIVE"}
            """ + SUCCESS_END + CARD_META;

    static final String PREVIEW_REVOKED = SUCCESS + """
            {"code":"Xk7mPq2RtYzA","status":"REVOKED","expiresAt":"2026-12-15T18:00:00+09:00",
            "canAccept":false,"cannotAcceptReason":"NOT_ACTIVE"}
            """ + SUCCESS_END + CARD_META;

    static final String PREVIEW_ACCEPTED = SUCCESS + """
            {"code":"Xk7mPq2RtYzA","status":"ACCEPTED","expiresAt":"2026-12-15T18:00:00+09:00",
            "canAccept":false,"cannotAcceptReason":"NOT_ACTIVE"}
            """ + SUCCESS_END + CARD_META;

    static final String ACCEPTED = SUCCESS + """
            {"pet":{"id":40,"speciesId":1,"name":"모찌","morphs":[],"customMorph":"달마시안","hatchedAt":"2026-04-10",
            "adoptedAt":"2026-12-08","lifeStageId":2,"stageCertainty":"CONFIRMED","sex":"UNKNOWN","sexCertainty":"UNKNOWN",
            "photoFileId":303,"createdAt":"2026-12-08T10:00:00Z","updatedAt":"2026-12-08T10:00:00Z",
            "registrationSource":"HANDOVER","acquisitionType":"RECEIVED"},
            "routines":[{"routineId":120,"id":120,"petId":40,"careItemCode":"FEED","careItemName":"급여",
            "active":true,"intervalDays":1,"cycleSource":"HANDOVER","source":"HANDOVER",
            "defaultCycleDays":null,"minDays":null,"maxDays":null,"isOutOfRange":null,"nextDueAt":"2026-12-08T12:00:00+09:00",
            "startDate":"2026-12-08","guidelineVersion":null,"recordType":null,"foodName":null,"description":null}],
            "routinesImported":true}
            """ + SUCCESS_END + ACCEPT_META;

    static final String ACCEPTED_GUIDELINE = SUCCESS + """
            {"pet":{"id":40,"speciesId":1,"name":"모찌","morphs":[],"customMorph":"달마시안","hatchedAt":"2026-04-10",
            "adoptedAt":"2026-12-08","lifeStageId":2,"stageCertainty":"CONFIRMED","sex":"UNKNOWN","sexCertainty":"UNKNOWN",
            "photoFileId":303,"createdAt":"2026-12-08T10:00:00Z","updatedAt":"2026-12-08T10:00:00Z",
            "registrationSource":"HANDOVER","acquisitionType":"RECEIVED"},
            "routines":[{"routineId":120,"id":120,"petId":40,"careItemCode":"FEED","careItemName":"급여",
            "active":true,"intervalDays":1,"cycleSource":"GUIDELINE","source":"GUIDELINE",
            "defaultCycleDays":1,"minDays":1,"maxDays":2,"isOutOfRange":false,"nextDueAt":"2026-12-08T12:00:00+09:00",
            "startDate":"2026-12-08","guidelineVersion":"2026.12","recordType":null,"foodName":null,"description":null}],
            "routinesImported":false}
            """ + SUCCESS_END + ACCEPT_META;

    static final String SENT = SUCCESS + """
            {"items":[{"code":"Xk7mPq2RtYzA","url":"https://dev.pabom.app/h/Xk7mPq2RtYzA",
            "pet":{"id":12,"name":"모찌","photoUrl":"https://example.com/signed-representative"},"status":"ACTIVE",
            "handoverDate":"2026-12-08","share":{"routines":true,"recordDays":14,"photoCount":1},
            "shareSenderNickname":true,"createdAt":"2026-12-08T18:00:00+09:00","expiresAt":"2026-12-15T18:00:00+09:00",
            "viewCount":3,"acceptedAt":null,"revokedAt":null}]}
            """ + SUCCESS_END + COLLECTION_META;

    static final String EMPTY_SENT = SUCCESS + """
            {"items":[]}
            """ + SUCCESS_END + COLLECTION_META;

    static final String REVOKED = SUCCESS + """
            {"code":"Xk7mPq2RtYzA","status":"REVOKED","revokedAt":"2026-12-08T19:00:00+09:00"}
            """ + SUCCESS_END + CARD_META;

    static final String ADOPTED_AT_INVALID = ERROR + "ADOPTED_AT_INVALID" + MESSAGE
            + "데려온 날은 미래일 수 없습니다." + ERROR_END;

    static final String AUTH_REQUIRED = ERROR + "AUTH_REQUIRED" + MESSAGE
            + "인증이 필요합니다." + ERROR_END;

    static final String CARE_STANDARD_DATA_MISSING = ERROR + "CARE_STANDARD_DATA_MISSING" + MESSAGE
            + "가이드라인 관리 기준 데이터가 누락되었습니다." + ERROR_END;

    static final String GUIDELINE_VERSION_CONFLICT = ERROR + "GUIDELINE_VERSION_CONFLICT" + MESSAGE
            + "동일 적용일의 게시 가이드라인이 여러 개입니다." + ERROR_END;

    static final String HANDOVER_ALREADY_ACCEPTED = ERROR + "HANDOVER_ALREADY_ACCEPTED" + MESSAGE
            + "이미 수락된 인계 카드입니다." + ERROR_END;

    static final String HANDOVER_NOT_ACTIVE = ERROR + "HANDOVER_NOT_ACTIVE" + MESSAGE
            + "사용할 수 있는 인계 카드가 아닙니다." + ERROR_END;

    static final String HANDOVER_NOT_FOUND = ERROR + "HANDOVER_NOT_FOUND" + MESSAGE
            + "인계 카드를 찾을 수 없습니다." + ERROR_END;

    static final String HATCHED_AT_INVALID = ERROR + "HATCHED_AT_INVALID" + MESSAGE
            + "부화일은 미래일 수 없습니다." + ERROR_END;

    static final String INTERNAL_SERVER_ERROR = ERROR + "INTERNAL_SERVER_ERROR" + MESSAGE
            + "서버 내부 오류가 발생했습니다." + ERROR_END;

    static final String LIFE_STAGE_INVALID = ERROR + "LIFE_STAGE_INVALID" + MESSAGE
            + "유효하지 않은 성장 단계입니다." + ERROR_END;

    static final String MORPH_INVALID = ERROR + "MORPH_INVALID" + MESSAGE
            + "해당 종에서 선택할 수 없는 모프입니다." + ERROR_END;

    static final String PET_NAME_INVALID = ERROR + "PET_NAME_INVALID" + MESSAGE
            + "개체 이름은 1자 이상 20자 이하여야 합니다." + ERROR_END;

    static final String PET_NOT_FOUND = ERROR + "PET_NOT_FOUND" + MESSAGE
            + "개체를 찾을 수 없습니다." + ERROR_END;

    static final String RATE_LIMITED = ERROR + "RATE_LIMITED" + MESSAGE
            + "인계 카드 조회 요청 제한을 초과했습니다." + ERROR_END;

    static final String STAGE_REQUIRED = ERROR + "STAGE_REQUIRED" + MESSAGE
            + "성장 단계 정확성이 확정 또는 추정이면 성장 단계가 필요합니다." + ERROR_END;

    static final String TERMS_NOT_AGREED = ERROR + "TERMS_NOT_AGREED" + MESSAGE
            + "필수 약관에 모두 동의해야 합니다." + ERROR_END;

    static final String TOKEN_EXPIRED = ERROR + "TOKEN_EXPIRED" + MESSAGE
            + "Access Token이 만료되었습니다." + ERROR_END;

    static final String TOKEN_INVALID = ERROR + "TOKEN_INVALID" + MESSAGE
            + "Access Token이 유효하지 않습니다." + ERROR_END;

    static final String USER_WITHDRAWN = ERROR + "USER_WITHDRAWN" + MESSAGE
            + "탈퇴한 사용자입니다." + ERROR_END;

    static final String VALIDATION_FAILED = ERROR + "VALIDATION_FAILED" + MESSAGE
            + "요청값이 누락되었거나 올바르지 않습니다." + ERROR_END;
}
