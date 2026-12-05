package com.pabom.backend.pet.presentation.docs;

public final class PetOpenApiExamples {

    private static final String PHOTO_LIMIT_START = "{\"resultType\":\"FAIL\",\"success\":null,\"error\":{\"code\":\"PHOTO_LIMIT_EXCEEDED\",\"message\":\"사진 보유 한도를 초과했습니다.\",\"details\":null},\"meta\":{\"timestamp\":\"2026-12-05T00:00:00\",\"path\":\"";
    public static final String CREATE_PHOTO_LIMIT = PHOTO_LIMIT_START + "/api/v1/pets\"}}";
    public static final String UPDATE_PHOTO_LIMIT = PHOTO_LIMIT_START + "/api/v1/pets/12\"}}";

    private PetOpenApiExamples() {
    }

    public static final String CREATE_REQUEST = """
            {"clientRequestId":"550e8400-e29b-41d4-a716-446655440000","speciesId":1,"name":"콩이","morphIds":[2,4],"customMorph":null,"hatchedAt":"2026-03-02","adoptedAt":"2026-04-10","lifeStageId":2,"stageCertainty":"CONFIRMED","sex":"FEMALE","sexCertainty":"ESTIMATED","photoFileId":null}
            """;

    public static final String UPDATE_REQUEST = """
            {"lifeStageId":3,"stageCertainty":"CONFIRMED"}
            """;

    public static final String CREATE_SUCCESS = """
            {"resultType":"SUCCESS","success":{"data":{"id":12,"speciesId":1,"name":"콩이","morphs":[{"id":2,"code":"HARLEQUIN","name":"할리퀸"},{"id":4,"code":"DALMATIAN","name":"달마시안"}],"customMorph":null,"hatchedAt":"2026-03-02","adoptedAt":"2026-04-10","lifeStageId":2,"stageCertainty":"CONFIRMED","sex":"FEMALE","sexCertainty":"ESTIMATED","photoFileId":null,"createdAt":"2026-10-18T07:52:18.222Z","updatedAt":"2026-10-18T07:52:18.222Z"}},"error":null,"meta":{"timestamp":"2026-10-18T07:52:18.222","path":"/api/v1/pets"}}
            """;

    public static final String LIST_SUCCESS = """
            {"resultType":"SUCCESS","success":{"data":[{"id":12,"name":"콩이","speciesId":1,"speciesName":"크레스티드 게코","morphs":[{"id":2,"code":"HARLEQUIN","name":"할리퀸"}],"customMorph":null,"lifeStageId":2,"lifeStageName":"준성체","photoFileId":null}]},"error":null,"meta":{"timestamp":"2026-10-18T07:52:18.222","path":"/api/v1/pets"}}
            """;

    public static final String DETAIL_SUCCESS = """
            {"resultType":"SUCCESS","success":{"data":{"id":12,"speciesId":1,"name":"콩이","morphs":[{"id":2,"code":"HARLEQUIN","name":"할리퀸"}],"customMorph":null,"hatchedAt":"2026-03-02","adoptedAt":"2026-04-10","lifeStageId":2,"stageCertainty":"CONFIRMED","sex":"FEMALE","sexCertainty":"ESTIMATED","photoFileId":null,"createdAt":"2026-10-18T07:52:18.222Z","updatedAt":"2026-10-18T07:52:18.222Z"}},"error":null,"meta":{"timestamp":"2026-10-18T07:52:18.222","path":"/api/v1/pets/12"}}
            """;

    public static final String UPDATE_SUCCESS = """
            {"resultType":"SUCCESS","success":{"data":{"id":12,"speciesId":1,"name":"콩이","morphs":[{"id":2,"code":"HARLEQUIN","name":"할리퀸"}],"customMorph":null,"hatchedAt":"2026-03-02","adoptedAt":"2026-04-10","lifeStageId":3,"stageCertainty":"CONFIRMED","sex":"FEMALE","sexCertainty":"ESTIMATED","photoFileId":null,"createdAt":"2026-10-18T07:52:18.222Z","updatedAt":"2026-10-18T08:10:00.000Z"}},"error":null,"meta":{"timestamp":"2026-10-18T08:10:00.000","path":"/api/v1/pets/12"}}
            """;

    public static final String APPLICABLE_GUIDELINE_NOT_FOUND = """
            {"resultType":"FAIL","success":null,"error":{"code":"APPLICABLE_GUIDELINE_NOT_FOUND","message":"현재 적용 가능한 게시 가이드라인이 없습니다.","details":null},"meta":{"timestamp":"2026-10-18T08:10:00.000","path":"/api/v1/pets/12"}}
            """;
    public static final String GUIDELINE_VERSION_CONFLICT = """
            {"resultType":"FAIL","success":null,"error":{"code":"GUIDELINE_VERSION_CONFLICT","message":"동일 적용일의 게시 가이드라인이 여러 개입니다.","details":null},"meta":{"timestamp":"2026-10-18T08:10:00.000","path":"/api/v1/pets/12"}}
            """;
    public static final String CARE_STANDARD_DATA_MISSING = """
            {"resultType":"FAIL","success":null,"error":{"code":"CARE_STANDARD_DATA_MISSING","message":"가이드라인 관리 기준 데이터가 누락되었습니다.","details":null},"meta":{"timestamp":"2026-10-18T08:10:00.000","path":"/api/v1/pets/12"}}
            """;

    public static final String VALIDATION_FAILED = """
            {"resultType":"FAIL","success":null,"error":{"code":"VALIDATION_FAILED","message":"요청값이 누락되었거나 올바르지 않습니다.","details":null},"meta":{"timestamp":"2026-10-18T07:52:18.222","path":"/api/v1/pets"}}
            """;
    public static final String INVALID_TOKEN = """
            {"resultType":"FAIL","success":null,"error":{"code":"INVALID_TOKEN","message":"유효하지 않거나 만료된 인증 토큰입니다.","details":null},"meta":{"timestamp":"2026-10-18T07:52:18.222","path":"/api/v1/pets"}}
            """;
    public static final String SPECIES_NOT_FOUND = """
            {"resultType":"FAIL","success":null,"error":{"code":"SPECIES_NOT_FOUND","message":"종을 찾을 수 없습니다.","details":null},"meta":{"timestamp":"2026-10-18T07:52:18.222","path":"/api/v1/pets"}}
            """;
    public static final String PET_NOT_FOUND = """
            {"resultType":"FAIL","success":null,"error":{"code":"PET_NOT_FOUND","message":"개체를 찾을 수 없습니다.","details":null},"meta":{"timestamp":"2026-10-18T07:52:18.222","path":"/api/v1/pets/999"}}
            """;
    public static final String DELETE_INVALID_TOKEN = """
            {"resultType":"FAIL","success":null,"error":{"code":"INVALID_TOKEN","message":"유효하지 않거나 만료된 인증 토큰입니다.","details":null},"meta":{"timestamp":"2026-10-21T03:00:00","path":"/api/v1/pets/1"}}
            """;
    public static final String DELETE_PET_NOT_FOUND = """
            {"resultType":"FAIL","success":null,"error":{"code":"PET_NOT_FOUND","message":"개체를 찾을 수 없습니다.","details":null},"meta":{"timestamp":"2026-10-21T03:00:00","path":"/api/v1/pets/999"}}
            """;
    public static final String LIFE_STAGE_INVALID = """
            {"resultType":"FAIL","success":null,"error":{"code":"LIFE_STAGE_INVALID","message":"유효하지 않은 성장 단계입니다.","details":null},"meta":{"timestamp":"2026-10-18T07:52:18.222","path":"/api/v1/pets"}}
            """;
    public static final String STAGE_REQUIRED = """
            {"resultType":"FAIL","success":null,"error":{"code":"STAGE_REQUIRED","message":"성장 단계 정확성이 확정 또는 추정이면 성장 단계가 필요합니다.","details":null},"meta":{"timestamp":"2026-10-18T07:52:18.222","path":"/api/v1/pets"}}
            """;
    public static final String MORPH_INVALID = """
            {"resultType":"FAIL","success":null,"error":{"code":"MORPH_INVALID","message":"해당 종에서 선택할 수 없는 모프입니다.","details":null},"meta":{"timestamp":"2026-10-18T07:52:18.222","path":"/api/v1/pets"}}
            """;
    public static final String MORPH_DUPLICATED = """
            {"resultType":"FAIL","success":null,"error":{"code":"MORPH_DUPLICATED","message":"동일한 모프를 중복 선택할 수 없습니다.","details":null},"meta":{"timestamp":"2026-10-18T07:52:18.222","path":"/api/v1/pets"}}
            """;
    public static final String MORPH_COMBINATION_INVALID = """
            {"resultType":"FAIL","success":null,"error":{"code":"MORPH_COMBINATION_INVALID","message":"노멀 모프는 단독으로만 선택할 수 있습니다.","details":null},"meta":{"timestamp":"2026-10-18T07:52:18.222","path":"/api/v1/pets"}}
            """;
    public static final String CUSTOM_MORPH_INVALID = """
            {"resultType":"FAIL","success":null,"error":{"code":"CUSTOM_MORPH_INVALID","message":"기타 모프는 40자 이하여야 합니다.","details":null},"meta":{"timestamp":"2026-10-18T07:52:18.222","path":"/api/v1/pets"}}
            """;
    public static final String PET_NAME_INVALID = """
            {"resultType":"FAIL","success":null,"error":{"code":"PET_NAME_INVALID","message":"개체 이름은 1자 이상 20자 이하여야 합니다.","details":null},"meta":{"timestamp":"2026-10-18T07:52:18.222","path":"/api/v1/pets"}}
            """;
    public static final String HATCHED_AT_INVALID = """
            {"resultType":"FAIL","success":null,"error":{"code":"HATCHED_AT_INVALID","message":"부화일은 미래일 수 없습니다.","details":null},"meta":{"timestamp":"2026-10-18T07:52:18.222","path":"/api/v1/pets"}}
            """;
    public static final String ADOPTED_AT_INVALID = """
            {"resultType":"FAIL","success":null,"error":{"code":"ADOPTED_AT_INVALID","message":"데려온 날은 미래일 수 없습니다.","details":null},"meta":{"timestamp":"2026-10-18T07:52:18.222","path":"/api/v1/pets"}}
            """;
    public static final String PET_PHOTO_INVALID = """
            {"resultType":"FAIL","success":null,"error":{"code":"PET_PHOTO_INVALID","message":"사용할 수 없는 개체 사진 파일입니다.","details":null},"meta":{"timestamp":"2026-10-18T07:52:18.222","path":"/api/v1/pets"}}
            """;
}
