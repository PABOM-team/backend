package com.pabom.backend.record.presentation.docs;

import com.pabom.backend.config.SwaggerConfig;
import com.pabom.backend.config.OpenApiSchemas;
import com.pabom.backend.global.response.ApiResponseBody;
import com.pabom.backend.global.security.AuthUser;
import com.pabom.backend.record.presentation.response.PetPhotosResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.ExampleObject;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.ResponseEntity;

@Tag(name = "Pet", description = "개체 관련 API")
public interface PetPhotosControllerDocs {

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

    String PHOTOS_PATH = "/api/v1/pets/12/photos";
    String PHOTOS_SUMMARY_PATH = PHOTOS_PATH + "/summary";
    String ERROR_META = "null" + META;
    String RECORD_NOT_FOUND = ERROR_START + "RECORD_NOT_FOUND" + MESSAGE + "기록을 찾을 수 없습니다." + DETAILS;
    String SUMMARY_OK = """
            {"resultType":"SUCCESS","success":{"data":{"totalPhotoCount":1,"totalItemCount":1,"recent":[{"photoId":301,"url":"https://example.com/signed","itemId":905}],"kinds":[{"kind":"FEED","label":"급여","photoCount":1,"itemCount":1}]}},"error":null,"meta":{"timestamp":"2026-12-05T00:00:00","path":"/api/v1/pets/12/photos/summary"}}
            """;
    String SUMMARY_EMPTY = """
            {"resultType":"SUCCESS","success":{"data":{"totalPhotoCount":0,"totalItemCount":0,"recent":[],"kinds":[]}},"error":null,"meta":{"timestamp":"2026-12-05T00:00:00","path":"/api/v1/pets/12/photos/summary"}}
            """;
    String LIST_OK = """
            {"resultType":"SUCCESS","success":{"data":{"items":[{"itemType":"RECORD","recordId":905,"date":"2026-12-05T09:00:00+09:00","kind":"FEED","kindLabel":"급여","memo":null,"photos":[{"photoId":301,"url":"https://example.com/signed","width":1600,"height":1200,"order":0}]}],"nextCursor":null}},"error":null,"meta":{"timestamp":"2026-12-05T00:00:00","path":"/api/v1/pets/12/photos"}}
            """;

    String LIST_HANDOVER_OK = """
            {"resultType":"SUCCESS","success":{"data":{"items":[{"itemType":"HANDOVER","recordId":null,"date":"2026-12-05T09:00:00+09:00","kind":"HANDOVER","kindLabel":"인계받은 사진","memo":null,"photos":[{"photoId":302,"url":"https://example.com/signed","width":1600,"height":1200,"order":0}],"itemId":-302}],"nextCursor":null}},"error":null,"meta":{"timestamp":"2026-12-05T00:00:00","path":"/api/v1/pets/12/photos"}}
            """;

    @Operation(summary = "개체별 사진첩 요약 조회", description = "최근 사진 최대 5장과 관리 항목별 집계를 반환합니다.",
            security = @SecurityRequirement(name = SwaggerConfig.AUTHORIZATION))
    @ApiResponse(responseCode = "200", description = "요약 조회 성공", content = @Content(
            schema = @Schema(implementation = OpenApiSchemas.PetPhotosSummaryEnvelope.class), examples = {
            @ExampleObject(name = "사진 있음", value = SUMMARY_OK),
            @ExampleObject(name = "사진 없음", value = SUMMARY_EMPTY)}))
    @ApiResponse(responseCode = "400", description = "잘못된 요청", content = @Content(
            schema = @Schema(implementation = OpenApiSchemas.ErrorEnvelope.class), examples =
            @ExampleObject(name = "VALIDATION_FAILED", value = VALIDATION_FAILED
                    + "{\"field\":\"petId\",\"message\":\"올바른 형식의 값이 아닙니다.\"}" + META + PHOTOS_SUMMARY_PATH + END)))
    @ApiResponse(responseCode = "401", description = "인증 실패", content = @Content(
            schema = @Schema(implementation = OpenApiSchemas.ErrorEnvelope.class), examples = {
            @ExampleObject(name = "AUTH_REQUIRED", value = AUTH_REQUIRED + ERROR_META + PHOTOS_SUMMARY_PATH + END),
            @ExampleObject(name = "TOKEN_EXPIRED", value = TOKEN_EXPIRED + ERROR_META + PHOTOS_SUMMARY_PATH + END),
            @ExampleObject(name = "TOKEN_INVALID", value = TOKEN_INVALID + ERROR_META + PHOTOS_SUMMARY_PATH + END),
            @ExampleObject(name = "USER_WITHDRAWN", value = USER_WITHDRAWN + ERROR_META + PHOTOS_SUMMARY_PATH + END)}))
    @ApiResponse(responseCode = "404", description = "개체 없음", content = @Content(
            schema = @Schema(implementation = OpenApiSchemas.ErrorEnvelope.class), examples =
            @ExampleObject(name = "PET_NOT_FOUND", value = PET_NOT_FOUND + ERROR_META + PHOTOS_SUMMARY_PATH + END)))
    ResponseEntity<ApiResponseBody<PetPhotosResponse.Summary>> photosSummary(Long petId,
            @Parameter(hidden = true) AuthUser user, @Parameter(hidden = true) HttpServletRequest request);

    @Operation(summary = "개체별 사진첩 목록 조회", description = "사진 시각과 항목 ID 내림차순으로 조회합니다. 인계 사진은 HANDOVER 항목입니다.",
            security = @SecurityRequirement(name = SwaggerConfig.AUTHORIZATION))
    @ApiResponse(responseCode = "200", description = "목록 조회 성공", content = @Content(
            schema = @Schema(implementation = OpenApiSchemas.PetPhotosEnvelope.class), examples = {
            @ExampleObject(name = "기록 사진", value = LIST_OK), @ExampleObject(name = "인계 사진", value = LIST_HANDOVER_OK)}))
    @ApiResponse(responseCode = "400", description = "잘못된 요청", content = @Content(
            schema = @Schema(implementation = OpenApiSchemas.ErrorEnvelope.class), examples =
            @ExampleObject(name = "VALIDATION_FAILED", value = VALIDATION_FAILED + ERROR_META + PHOTOS_PATH + END)))
    @ApiResponse(responseCode = "401", description = "인증 실패", content = @Content(
            schema = @Schema(implementation = OpenApiSchemas.ErrorEnvelope.class), examples = {
            @ExampleObject(name = "AUTH_REQUIRED", value = AUTH_REQUIRED + ERROR_META + PHOTOS_PATH + END),
            @ExampleObject(name = "TOKEN_EXPIRED", value = TOKEN_EXPIRED + ERROR_META + PHOTOS_PATH + END),
            @ExampleObject(name = "TOKEN_INVALID", value = TOKEN_INVALID + ERROR_META + PHOTOS_PATH + END),
            @ExampleObject(name = "USER_WITHDRAWN", value = USER_WITHDRAWN + ERROR_META + PHOTOS_PATH + END)}))
    @ApiResponse(responseCode = "404", description = "개체 또는 시작 기록 없음", content = @Content(
            schema = @Schema(implementation = OpenApiSchemas.ErrorEnvelope.class), examples = {
            @ExampleObject(name = "PET_NOT_FOUND", value = PET_NOT_FOUND + ERROR_META + PHOTOS_PATH + END),
            @ExampleObject(name = "RECORD_NOT_FOUND", value = RECORD_NOT_FOUND + ERROR_META + PHOTOS_PATH + END)}))
    ResponseEntity<ApiResponseBody<PetPhotosResponse>> photos(Long petId,
            @Parameter(description = "관리 항목 코드 또는 HANDOVER. 쉼표로 복수 지정할 수 있습니다.", example = "FEED") String kind,
            @Parameter(description = "이전 응답의 nextCursor") String cursor,
            @Parameter(description = "페이지 크기 (1~50, 기본 30)") int size,
            @Parameter(description = "첫 항목에 포함할 기록 ID 또는 인계 사진의 itemId. cursor와 함께 지정할 수 없습니다.") Long startItemId,
            @Parameter(hidden = true) AuthUser user, @Parameter(hidden = true) HttpServletRequest request);
}
