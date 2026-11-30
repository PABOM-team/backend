package com.pabom.backend.record.presentation.docs;

import com.pabom.backend.config.OpenApiSchemas;
import com.pabom.backend.config.SwaggerConfig;
import com.pabom.backend.global.response.ApiResponseBody;
import com.pabom.backend.global.security.AuthUser;
import com.pabom.backend.record.presentation.response.AlbumResponse;
import com.pabom.backend.record.presentation.response.AlbumSummaryResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.headers.Header;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.ExampleObject;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.ResponseEntity;

@Tag(name = "Pet", description = "개체 관련 API")
public interface PetAlbumControllerDocs {
    String SUMMARY_SUCCESS = """
            {"resultType":"SUCCESS","success":{"data":{"petId":12,"totalCount":1,"remainingCount":0,"items":[{"recordId":905,"itemCode":"FEED","itemName":"급여","occurredAt":"2026-11-30T12:30:00+09:00","photo":{"fileId":301,"url":"https://example.com/presigned-url"}}]}},"error":null,"meta":{"timestamp":"2026-11-30T04:00:00","path":"/api/v1/pets/12/album/summary"}}
            """;
    String SUMMARY_EMPTY = """
            {"resultType":"SUCCESS","success":{"data":{"petId":12,"totalCount":0,"remainingCount":0,"items":[]}},"error":null,"meta":{"timestamp":"2026-11-30T04:00:00","path":"/api/v1/pets/12/album/summary"}}
            """;
    String ALBUM_SUCCESS = """
            {"resultType":"SUCCESS","success":{"data":{"petId":12,"petName":"콩이","totalCount":2,"items":[{"recordId":905,"itemCode":"FEED","itemName":"급여","occurredAt":"2026-11-30T12:30:00+09:00","photo":{"fileId":301,"url":"https://example.com/presigned-url"},"recordType":"DONE","timePrecision":"EXACT","outcome":"EATING_TRACE_FOUND","valueNum":null,"unit":null,"detailSummary":"먹은 흔적 있음","memo":"먹은 흔적을 확인했어요."}],"nextCursor":"MjAyNi0xMS0zMFQwMzozMDowMFp8OTA1"}},"error":null,"meta":{"timestamp":"2026-11-30T04:00:00","path":"/api/v1/pets/12/album"}}
            """;
    String ALBUM_EMPTY = """
            {"resultType":"SUCCESS","success":{"data":{"petId":12,"petName":"콩이","totalCount":0,"items":[],"nextCursor":null}},"error":null,"meta":{"timestamp":"2026-11-30T04:00:00","path":"/api/v1/pets/12/album"}}
            """;

    String LIST_PATH = "/api/v1/pets/12/album";
    String SUMMARY_PATH = LIST_PATH + "/summary";
    String ERROR_START = "{\"resultType\":\"FAIL\",\"success\":null,\"error\":{\"code\":\"";
    String MESSAGE = "\",\"message\":\"";
    String DETAILS = "\",\"details\":";
    String META = "},\"meta\":{\"timestamp\":\"2026-11-30T04:00:00\",\"path\":\"";
    String END = "\"}}";
    String VALIDATION_FAILED = ERROR_START + "VALIDATION_FAILED" + MESSAGE + "요청값이 누락되었거나 올바르지 않습니다." + DETAILS;
    String AUTH_REQUIRED = ERROR_START + "AUTH_REQUIRED" + MESSAGE + "인증이 필요합니다." + DETAILS;
    String TOKEN_EXPIRED = ERROR_START + "TOKEN_EXPIRED" + MESSAGE + "Access Token이 만료되었습니다." + DETAILS;
    String TOKEN_INVALID = ERROR_START + "TOKEN_INVALID" + MESSAGE + "Access Token이 유효하지 않습니다." + DETAILS;
    String USER_WITHDRAWN = ERROR_START + "USER_WITHDRAWN" + MESSAGE + "탈퇴한 사용자입니다." + DETAILS;
    String PET_NOT_FOUND = ERROR_START + "PET_NOT_FOUND" + MESSAGE + "개체를 찾을 수 없습니다." + DETAILS;

    @Operation(summary = "개체 사진첩 미리보기",
            description = "최신 사진을 최대 5개 반환합니다. 사진 URL이 만료되면 API를 다시 조회하세요.",
            security = @SecurityRequirement(name = SwaggerConfig.AUTHORIZATION))
    @ApiResponse(responseCode = "200", description = "조회 성공",
            headers = @Header(name = "Cache-Control", schema = @Schema(example = "no-store")),
            content = @Content(schema = @Schema(implementation = OpenApiSchemas.AlbumSummaryResponseEnvelope.class), examples = {
                    @ExampleObject(name = "사진 있음", value = SUMMARY_SUCCESS),
                    @ExampleObject(name = "빈 목록", value = SUMMARY_EMPTY)
            }))
    @ApiResponse(responseCode = "400", description = "요청 검증 실패",
            content = @Content(schema = @Schema(implementation = OpenApiSchemas.ErrorEnvelope.class), examples = {
                    @ExampleObject(name = "VALIDATION_FAILED", value = VALIDATION_FAILED + "{\"field\":\"petId\",\"message\":\"올바른 형식의 값이 아닙니다.\"}" + META + SUMMARY_PATH + END)
            }))
    @ApiResponse(responseCode = "401", description = "인증 실패",
            content = @Content(schema = @Schema(implementation = OpenApiSchemas.ErrorEnvelope.class), examples = {
                    @ExampleObject(name = "AUTH_REQUIRED", value = AUTH_REQUIRED + "null" + META + SUMMARY_PATH + END),
                    @ExampleObject(name = "TOKEN_EXPIRED", value = TOKEN_EXPIRED + "null" + META + SUMMARY_PATH + END),
                    @ExampleObject(name = "TOKEN_INVALID", value = TOKEN_INVALID + "null" + META + SUMMARY_PATH + END),
                    @ExampleObject(name = "USER_WITHDRAWN", value = USER_WITHDRAWN + "null" + META + SUMMARY_PATH + END)
            }))
    @ApiResponse(responseCode = "404", description = "소유 개체 없음",
            content = @Content(schema = @Schema(implementation = OpenApiSchemas.ErrorEnvelope.class), examples = {
                    @ExampleObject(name = "PET_NOT_FOUND", value = PET_NOT_FOUND + "null" + META + SUMMARY_PATH + END)
            }))
    ResponseEntity<ApiResponseBody<AlbumSummaryResponse>> summary(
            @Parameter(description = "본인 소유 개체 ID", required = true) Long petId,
            @Parameter(hidden = true) AuthUser user, @Parameter(hidden = true) HttpServletRequest request);

    @Operation(summary = "개체 사진첩 조회",
            description = "발생 시각과 기록 ID 내림차순으로 조회합니다. 필터가 바뀌면 커서 없이 첫 페이지부터 요청하세요. 사진 URL이 만료되면 API를 다시 조회하세요.",
            security = @SecurityRequirement(name = SwaggerConfig.AUTHORIZATION))
    @ApiResponse(responseCode = "200", description = "조회 성공",
            headers = @Header(name = "Cache-Control", schema = @Schema(example = "no-store")),
            content = @Content(schema = @Schema(implementation = OpenApiSchemas.AlbumResponseEnvelope.class), examples = {
                    @ExampleObject(name = "사진 있음", value = ALBUM_SUCCESS),
                    @ExampleObject(name = "빈 목록", value = ALBUM_EMPTY)
            }))
    @ApiResponse(responseCode = "400", description = "요청 검증 실패",
            content = @Content(schema = @Schema(implementation = OpenApiSchemas.ErrorEnvelope.class), examples = {
                    @ExampleObject(name = "VALIDATION_FAILED", value = VALIDATION_FAILED + "null" + META + LIST_PATH + END)
            }))
    @ApiResponse(responseCode = "401", description = "인증 실패",
            content = @Content(schema = @Schema(implementation = OpenApiSchemas.ErrorEnvelope.class), examples = {
                    @ExampleObject(name = "AUTH_REQUIRED", value = AUTH_REQUIRED + "null" + META + LIST_PATH + END),
                    @ExampleObject(name = "TOKEN_EXPIRED", value = TOKEN_EXPIRED + "null" + META + LIST_PATH + END),
                    @ExampleObject(name = "TOKEN_INVALID", value = TOKEN_INVALID + "null" + META + LIST_PATH + END),
                    @ExampleObject(name = "USER_WITHDRAWN", value = USER_WITHDRAWN + "null" + META + LIST_PATH + END)
            }))
    @ApiResponse(responseCode = "404", description = "소유 개체 없음",
            content = @Content(schema = @Schema(implementation = OpenApiSchemas.ErrorEnvelope.class), examples = {
                    @ExampleObject(name = "PET_NOT_FOUND", value = PET_NOT_FOUND + "null" + META + LIST_PATH + END)
            }))
    ResponseEntity<ApiResponseBody<AlbumResponse>> list(
            @Parameter(description = "본인 소유 개체 ID", required = true) Long petId,
            @Parameter(description = "활성 관리 항목 코드. 생략 또는 공백이면 전체. 단일 FEED 또는 쉼표 구분 FEED,MIST",
                    examples = {@ExampleObject(name = "단일", value = "FEED"),
                            @ExampleObject(name = "복수", value = "FEED,MIST")}) String itemCodes,
            @Parameter(description = "이전 응답의 nextCursor. 첫 페이지에서는 생략",
                    example = "MjAyNi0xMS0zMFQwMzozMDowMFp8OTA1") String cursor,
            @Parameter(description = "페이지 크기", schema = @Schema(defaultValue = "20", minimum = "1", maximum = "50"))
            int size,
            @Parameter(hidden = true) AuthUser user, @Parameter(hidden = true) HttpServletRequest request);
}
