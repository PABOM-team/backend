package com.pabom.backend.handover.presentation;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.pabom.backend.auth.domain.error.AuthErrorCode;
import com.pabom.backend.config.SwaggerConfig;
import com.pabom.backend.config.OpenApiSchemas;
import com.pabom.backend.careguideline.domain.error.CareGuidelineQueryErrorCode;
import com.pabom.backend.global.error.GlobalErrorCode;
import io.swagger.v3.core.converter.AnnotatedType;
import io.swagger.v3.core.converter.ModelConverters;
import com.pabom.backend.global.error.BaseErrorCode;
import com.pabom.backend.handover.domain.HandoverError;
import com.pabom.backend.pet.domain.error.PetErrorCode;
import com.pabom.backend.species.domain.error.SpeciesErrorCode;
import io.swagger.v3.oas.models.Operation;
import io.swagger.v3.oas.models.examples.Example;
import io.swagger.v3.oas.models.headers.Header;
import io.swagger.v3.oas.models.media.Content;
import io.swagger.v3.oas.models.media.MediaType;
import io.swagger.v3.oas.models.media.StringSchema;
import io.swagger.v3.oas.models.responses.ApiResponse;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import java.util.List;
import java.util.Map;
import org.springdoc.core.customizers.GlobalOpenApiCustomizer;
import org.springdoc.core.models.GroupedOpenApi;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class HandoverOpenApi {
    static final String BASE = "/api/v1/handover-cards";
    static final String CODE = "Xk7mPq2RtYzA";
    static final String CREATE = """
            {"clientRequestId":"550e8400-e29b-41d4-a716-446655440000","petId":12,"handoverDate":"2026-12-08",
            "share":{"routines":true,"recordDays":14,"photoIds":[101]},"shareSenderNickname":true,"consentAgreed":true}
            """;
    static final String ACCEPT = """
            {"clientRequestId":"550e8400-e29b-41d4-a716-446655440001","name":"모찌","hatchedOn":"2026-04-10",
            "stageCertainty":"CONFIRMED","lifeStageId":2,"acquiredOn":"2026-12-08","importRoutines":true}
            """;
    static final String CREATED = """
            {"code":"Xk7mPq2RtYzA","url":"https://dev.pabom.app/h/Xk7mPq2RtYzA","status":"ACTIVE",
            "expiresAt":"2026-12-15T18:00:00+09:00",
            "snapshotPreview":{"routinesCount":1,"historyCount":1,"hasPhoto":true,"photoCount":1}}
            """;
    static final String PREVIEW = """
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
            """;
    static final String INACTIVE = """
            {"code":"Xk7mPq2RtYzA","status":"EXPIRED","expiresAt":"2026-12-15T18:00:00+09:00",
            "canAccept":false,"cannotAcceptReason":"NOT_ACTIVE"}
            """;
    static final String ACCEPTED = """
            {"pet":{"id":40,"speciesId":1,"name":"모찌","morphs":[],"customMorph":"달마시안","hatchedAt":"2026-04-10",
            "adoptedAt":"2026-12-08","lifeStageId":2,"stageCertainty":"CONFIRMED","sex":"UNKNOWN","sexCertainty":"UNKNOWN",
            "photoFileId":303,"createdAt":"2026-12-08T10:00:00Z","updatedAt":"2026-12-08T10:00:00Z",
            "registrationSource":"HANDOVER","acquisitionType":"RECEIVED"},
            "routines":[{"routineId":120,"id":120,"petId":40,"careItemCode":"FEED","careItemName":"급여",
            "active":true,"intervalDays":1,"cycleSource":"HANDOVER","source":"HANDOVER",
            "defaultCycleDays":null,"minDays":null,"maxDays":null,"isOutOfRange":null,"nextDueAt":"2026-12-08T12:00:00+09:00",
            "startDate":"2026-12-08","guidelineVersion":null,"recordType":null,"foodName":null,"description":null}],
            "routinesImported":true}
            """;
    static final String SENT = """
            {"items":[{"code":"Xk7mPq2RtYzA","url":"https://dev.pabom.app/h/Xk7mPq2RtYzA",
            "pet":{"id":12,"name":"모찌","photoUrl":"https://example.com/signed-representative"},"status":"ACTIVE",
            "handoverDate":"2026-12-08","share":{"routines":true,"recordDays":14,"photoCount":1},
            "shareSenderNickname":true,"createdAt":"2026-12-08T18:00:00+09:00","expiresAt":"2026-12-15T18:00:00+09:00",
            "viewCount":3,"acceptedAt":null,"revokedAt":null}]}
            """;
    static final String REVOKED = """
            {"code":"Xk7mPq2RtYzA","status":"REVOKED","revokedAt":"2026-12-08T19:00:00+09:00"}
            """;

    @Bean
    GroupedOpenApi handoverApi() {
        return GroupedOpenApi.builder().group("Handover").pathsToMatch(BASE, BASE + "/**").build();
    }

    @Bean
    GlobalOpenApiCustomizer handoverExamples(ObjectMapper mapper) {
        return api -> {
            if (api.getPaths() == null || !api.getPaths().containsKey(BASE)) return;
            var schemas = ModelConverters.getInstance().resolveAsResolvedSchema(
                    new AnnotatedType(OpenApiSchemas.ErrorEnvelope.class).resolveAsRef(true));
            schemas.referencedSchemas.forEach(api.getComponents()::addSchemas);
            var collection = api.getPaths().get(BASE);
            var card = api.getPaths().get(BASE + "/{code}");
            var acceptPath = BASE + "/" + CODE + "/accept";
            var cardPath = BASE + "/" + CODE;
            Operation create = collection.getPost();
            Operation preview = card.getGet();
            Operation accept = api.getPaths().get(BASE + "/{code}/accept").getPost();
            Operation list = collection.getGet();
            Operation revoke = card.getDelete();

            requestExample(mapper, create, CREATE);
            requestExample(mapper, accept, ACCEPT);
            success(mapper, create, "201", BASE, Map.of("카드 생성", CREATED));

            var signedIn = PREVIEW.replace("\"canAccept\":false,\"cannotAcceptReason\":\"LOGIN_REQUIRED\"",
                    "\"canAccept\":true,\"cannotAcceptReason\":null");
            var privatePreview = signedIn.replace("\"senderNickname\":\"유나\"", "\"senderNickname\":null")
                    .replace("{\"url\":\"https://example.com/signed-representative\"}", "null")
                    .replace("[{\"itemName\":\"급여\",\"intervalDays\":1,\"intervalText\":\"매일\",\"reviewLabel\":null,\"versionLabel\":null}]", "null")
                    .replace("[{\"photoId\":101,\"url\":\"https://example.com/signed-album\"}]", "[]");
            preview.setSecurity(List.of(new SecurityRequirement(), new SecurityRequirement().addList(SwaggerConfig.AUTHORIZATION)));
            success(mapper, preview, "200", cardPath, Map.of(
                    "비로그인", PREVIEW, "로그인", signedIn, "공유 옵션 해제", privatePreview,
                    "보낸 사람", PREVIEW.replace("LOGIN_REQUIRED", "SELF"),
                    "만료", INACTIVE, "취소됨", INACTIVE.replace("EXPIRED", "REVOKED"),
                    "수락 완료", INACTIVE.replace("EXPIRED", "ACCEPTED")));
            preview.getResponses().get("200")
                    .addHeaderObject("Cache-Control", new Header().schema(new StringSchema().example("no-store")))
                    .addHeaderObject("X-Robots-Tag", new Header().schema(new StringSchema().example("noindex")));

            var generated = ACCEPTED.replace("\"cycleSource\":\"HANDOVER\",\"source\":\"HANDOVER\"",
                    "\"cycleSource\":\"GUIDELINE\",\"source\":\"GUIDELINE\"")
                    .replace("\"defaultCycleDays\":null,\"minDays\":null,\"maxDays\":null,\"isOutOfRange\":null",
                            "\"defaultCycleDays\":1,\"minDays\":1,\"maxDays\":2,\"isOutOfRange\":false")
                    .replace("\"guidelineVersion\":null", "\"guidelineVersion\":\"2026.12\"")
                    .replace("\"routinesImported\":true", "\"routinesImported\":false");
            success(mapper, accept, "201", acceptPath, Map.of("체크리스트 가져오기", ACCEPTED, "가이드라인 자동 생성", generated));
            success(mapper, list, "200", BASE, Map.of("보낸 카드", SENT, "빈 목록", "{\"items\":[]}"));
            success(mapper, revoke, "200", cardPath, Map.of("취소 완료", REVOKED));

            authErrors(mapper, create, BASE);
            authErrors(mapper, accept, acceptPath);
            authErrors(mapper, list, BASE);
            authErrors(mapper, revoke, cardPath);
            errors(mapper, create, BASE, AuthErrorCode.VALIDATION_FAILED, HandoverError.HANDOVER_RECORD_REQUIRED,
                    PetErrorCode.PET_NOT_FOUND, CareGuidelineQueryErrorCode.GUIDELINE_VERSION_CONFLICT,
                    CareGuidelineQueryErrorCode.CARE_STANDARD_DATA_MISSING, GlobalErrorCode.INTERNAL_SERVER_ERROR);
            errors(mapper, preview, cardPath, HandoverError.HANDOVER_NOT_FOUND, HandoverError.RATE_LIMITED, GlobalErrorCode.INTERNAL_SERVER_ERROR);
            errors(mapper, accept, acceptPath, AuthErrorCode.VALIDATION_FAILED, PetErrorCode.PET_NAME_INVALID,
                    PetErrorCode.HATCHED_AT_INVALID, PetErrorCode.ADOPTED_AT_INVALID, PetErrorCode.STAGE_REQUIRED,
                    SpeciesErrorCode.LIFE_STAGE_INVALID, PetErrorCode.MORPH_INVALID,
                    CareGuidelineQueryErrorCode.GUIDELINE_VERSION_CONFLICT, CareGuidelineQueryErrorCode.CARE_STANDARD_DATA_MISSING,
                    GlobalErrorCode.INTERNAL_SERVER_ERROR,
                    HandoverError.HANDOVER_NOT_FOUND, HandoverError.HANDOVER_NOT_ACTIVE, HandoverError.HANDOVER_ALREADY_ACCEPTED);
            errors(mapper, list, BASE, AuthErrorCode.VALIDATION_FAILED, GlobalErrorCode.INTERNAL_SERVER_ERROR);
            errors(mapper, revoke, cardPath, HandoverError.HANDOVER_NOT_FOUND, HandoverError.HANDOVER_NOT_ACTIVE, GlobalErrorCode.INTERNAL_SERVER_ERROR);
        };
    }

    private void authErrors(ObjectMapper mapper, Operation operation, String path) {
        errors(mapper, operation, path, AuthErrorCode.AUTH_REQUIRED, AuthErrorCode.TOKEN_INVALID,
                AuthErrorCode.TOKEN_EXPIRED, AuthErrorCode.USER_WITHDRAWN, HandoverError.TERMS_NOT_AGREED);
    }

    private void requestExample(ObjectMapper mapper, Operation operation, String json) {
        operation.getRequestBody().getContent().get("application/json").addExamples("요청", example(mapper, json));
    }

    private void success(ObjectMapper mapper, Operation operation, String status, String path, Map<String, String> variants) {
        ApiResponse response = operation.getResponses().get(status);
        if (response == null) response = new ApiResponse().description("성공");
        if (response.getContent() == null) response.setContent(new Content());
        var content = response.getContent();
        var media = content.get("application/json");
        if (media == null) media = content.get("*/*");
        if (media == null) media = new MediaType();
        content.remove("*/*");
        content.addMediaType("application/json", media);
        for (var variant : variants.entrySet()) {
            String body = "{\"resultType\":\"SUCCESS\",\"success\":{\"data\":" + variant.getValue()
                    + "},\"error\":null," + meta(path) + "}";
            media.addExamples(variant.getKey(), example(mapper, body));
        }
        operation.getResponses().addApiResponse(status, response);
    }

    private void errors(ObjectMapper mapper, Operation operation, String path, BaseErrorCode... errorCodes) {
        for (BaseErrorCode error : errorCodes) {
            var response = operation.getResponses().computeIfAbsent(String.valueOf(error.getStatus().value()),
                    code -> new ApiResponse().description(error.getStatus().getReasonPhrase()));
            var content = response.getContent();
            if (content == null) {
                content = new Content();
                response.setContent(content);
            }
            var media = content.get("application/json");
            if (media == null) {
                media = new MediaType().schema(new io.swagger.v3.oas.models.media.Schema<>().$ref(
                        "#/components/schemas/ErrorApiResponse"));
                content.addMediaType("application/json", media);
            }
            String body = "{\"resultType\":\"FAIL\",\"success\":null,\"error\":{\"code\":\""
                    + error.getCode() + "\",\"message\":\"" + error.getMessage() + "\",\"details\":null}," + meta(path) + "}";
            media.addExamples(error.getCode(), example(mapper, body));
        }
    }

    private String meta(String path) {
        return "\"meta\":{\"timestamp\":\"2026-12-08T09:00:00\",\"path\":\"" + path + "\"}";
    }

    private Example example(ObjectMapper mapper, String json) {
        try {
            return new Example().value(mapper.readTree(json));
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Invalid handover OpenAPI example", ex);
        }
    }
}
