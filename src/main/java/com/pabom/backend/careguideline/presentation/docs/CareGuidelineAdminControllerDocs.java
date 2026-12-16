package com.pabom.backend.careguideline.presentation.docs;

import static com.pabom.backend.careguideline.presentation.docs.CareGuidelineOpenApiExamples.*;
import com.pabom.backend.careguideline.domain.type.CareGuidelineImportMode;
import com.pabom.backend.careguideline.presentation.response.CareEnvironmentImportResponse;
import com.pabom.backend.careguideline.presentation.response.CareGuidelineImportResponse;
import com.pabom.backend.config.*;
import com.pabom.backend.global.response.ApiResponseBody;
import com.pabom.backend.global.security.AuthUser;
import io.swagger.v3.oas.annotations.*;
import io.swagger.v3.oas.annotations.media.*;
import io.swagger.v3.oas.annotations.responses.*;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import java.time.LocalDate;
import org.springframework.http.ResponseEntity;
import org.springframework.web.multipart.MultipartFile;

@Tag(name = "Admin Care Guideline", description = "관리자용 관리 가이드라인 API")
public interface CareGuidelineAdminControllerDocs {
    @Operation(
            summary = "관리 가이드라인 CSV 적재",
            description = """
                    ADMIN 전용입니다. multipart/form-data로 필수 CSV 5개와 선택 environments CSV를 보냅니다.
                    파일은 UTF-8이며 BOM을 허용합니다. environments에는 species_code, environment_code,
                    min_value, max_value, unit, description, evidence_source_label, source_refs, guideline_version이 필요합니다.
                    versionLabel은 모든 CSV의 guideline_version 값과 일치해야 합니다.
                    DRY_RUN은 COMMIT과 같은 검증을 수행하며 DB에 쓰지 않습니다. COMMIT은 한 트랜잭션에서 저장합니다.
                    기본 publish=false는 DRAFT를 만듭니다. 게시하려면 미등록 라벨로 먼저 DRY_RUN을 호출하고
                    같은 라벨·파일·effectiveFrom·publish=true로 COMMIT을 호출합니다. 등록된 버전은 재제출할 수 없습니다.
                    """,
            security = @SecurityRequirement(name = SwaggerConfig.AUTHORIZATION))
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "검증 또는 등록 성공",
                    content = @Content(schema = @Schema(implementation = OpenApiSchemas.CareGuidelineImportEnvelope.class),
                            examples = {@ExampleObject(name = "DRY_RUN 성공", value = DRY_RUN_SUCCESS),
                                    @ExampleObject(name = "COMMIT 및 게시 성공", value = COMMIT_SUCCESS)})),
            @ApiResponse(responseCode = "400", description = "CSV 헤더·필수값·타입·중복·참조·주기 검증 실패",
                    content = @Content(schema = @Schema(implementation = OpenApiSchemas.ErrorEnvelope.class),
                            examples = {@ExampleObject(name = "GUIDELINE_IMPORT_INVALID", value = VALIDATION_FAILED),
                                    @ExampleObject(name = "VALIDATION_FAILED", value = REQUEST_VALIDATION_FAILED)})),
            @ApiResponse(responseCode = "401", description = "인증 필요 또는 토큰 오류",
                    content = @Content(schema = @Schema(implementation = OpenApiSchemas.ErrorEnvelope.class),
                            examples = {@ExampleObject(name = "AUTH_REQUIRED", value = AUTH_REQUIRED),
                                    @ExampleObject(name = "TOKEN_EXPIRED", value = TOKEN_EXPIRED),
                                    @ExampleObject(name = "TOKEN_INVALID", value = TOKEN_INVALID),
                                    @ExampleObject(name = "USER_WITHDRAWN", value = USER_WITHDRAWN)})),
            @ApiResponse(responseCode = "403", description = "ADMIN 권한 필요",
                    content = @Content(schema = @Schema(implementation = OpenApiSchemas.ErrorEnvelope.class),
                            examples = @ExampleObject(name = "ADMIN_REQUIRED", value = ADMIN_REQUIRED))),
            @ApiResponse(responseCode = "409", description = "동일 versionLabel 등록됨",
                    content = @Content(schema = @Schema(implementation = OpenApiSchemas.ErrorEnvelope.class),
                            examples = @ExampleObject(name = "GUIDELINE_VERSION_DUPLICATED", value = VERSION_DUPLICATED))),
            @ApiResponse(responseCode = "413", description = "서버의 multipart 업로드 한도 초과",
                    content = @Content(schema = @Schema(implementation = OpenApiSchemas.ErrorEnvelope.class),
                            examples = @ExampleObject(name = "FILE_TOO_LARGE", value = FILE_TOO_LARGE)))
    })
    ResponseEntity<ApiResponseBody<CareGuidelineImportResponse>> importCsv(
            @Parameter(description = "가이드라인 버전. CSV guideline_version과 정확히 일치", example = "1.2", required = true) String versionLabel,
            @Parameter(description = "DRY_RUN 또는 COMMIT", example = "DRY_RUN", required = true) CareGuidelineImportMode mode,
            @Parameter(description = "COMMIT 시 즉시 게시 여부", example = "false") boolean publish,
            @Parameter(description = "게시 적용일. publish=true이면 필수", example = "2026-11-01") LocalDate effectiveFrom,
            @Parameter(description = "stages.csv", required = true, schema = @Schema(type = "string", format = "binary")) MultipartFile stages,
            @Parameter(description = "items.csv", required = true, schema = @Schema(type = "string", format = "binary")) MultipartFile items,
            @Parameter(description = "standards.csv", required = true, schema = @Schema(type = "string", format = "binary")) MultipartFile standards,
            @Parameter(description = "stage_thresholds.csv", required = true, schema = @Schema(type = "string", format = "binary")) MultipartFile stageThresholds,
            @Parameter(description = "descriptions.csv", required = true, schema = @Schema(type = "string", format = "binary")) MultipartFile descriptions,
            @Parameter(description = "환경 기준표 CSV. 생략하면 기존 5개 파일만 등록", schema = @Schema(type = "string", format = "binary")) MultipartFile environments,
            @Parameter(hidden = true) AuthUser authUser,
            @Parameter(hidden = true) HttpServletRequest request);

    @Operation(summary = "기존 게시 버전에 환경 기준표 최초 적재",
            description = """
                    ADMIN 전용입니다. versionLabel과 mode를 쿼리 파라미터로 보내고 multipart/form-data의
                    environments에 UTF-8 CSV 한 개를 첨부합니다. BOM을 허용하며 파일당 한도는 2MB입니다.
                    CSV의 guideline_version은 versionLabel과 일치해야 합니다.
                    DRY_RUN은 적재 예정 행 수를 반환하며 저장하지 않습니다. COMMIT은 검증을 다시 수행하고
                    환경 행 전체를 저장합니다. 대상 버전, 게시 상태 및 적용일을 유지합니다.
                    대상 버전에 환경 기준이 한 행이라도 있으면 두 모드 모두 409를 반환합니다.
                    """,
            security = @SecurityRequirement(name = SwaggerConfig.AUTHORIZATION))
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "환경 CSV 검증 또는 적재 성공",
                    content = @Content(schema = @Schema(implementation = OpenApiSchemas.CareEnvironmentImportEnvelope.class),
                            examples = {@ExampleObject(name = "DRY_RUN", value = CareEnvironmentImportOpenApiExamples.DRY_RUN),
                                    @ExampleObject(name = "COMMIT", value = CareEnvironmentImportOpenApiExamples.COMMIT)})),
            @ApiResponse(responseCode = "400", description = "필수 파라미터, 파일 형식, CSV 행 검증 실패",
                    content = @Content(schema = @Schema(implementation = OpenApiSchemas.ErrorEnvelope.class),
                            examples = {@ExampleObject(name = "VALIDATION_FAILED", value = CareEnvironmentImportOpenApiExamples.INVALID_REQUEST),
                                    @ExampleObject(name = "GUIDELINE_IMPORT_INVALID", value = CareEnvironmentImportOpenApiExamples.CSV_INVALID)})),
            @ApiResponse(responseCode = "401", description = "인증 필요 또는 토큰 오류",
                    content = @Content(schema = @Schema(implementation = OpenApiSchemas.ErrorEnvelope.class),
                            examples = {@ExampleObject(name = "AUTH_REQUIRED", value = CareEnvironmentImportOpenApiExamples.AUTH_REQUIRED),
                                    @ExampleObject(name = "TOKEN_EXPIRED", value = CareEnvironmentImportOpenApiExamples.TOKEN_EXPIRED),
                                    @ExampleObject(name = "TOKEN_INVALID", value = CareEnvironmentImportOpenApiExamples.TOKEN_INVALID),
                                    @ExampleObject(name = "USER_WITHDRAWN", value = CareEnvironmentImportOpenApiExamples.USER_WITHDRAWN)})),
            @ApiResponse(responseCode = "403", description = "ADMIN 권한 필요",
                    content = @Content(schema = @Schema(implementation = OpenApiSchemas.ErrorEnvelope.class),
                            examples = @ExampleObject(name = "ADMIN_REQUIRED", value = CareEnvironmentImportOpenApiExamples.ADMIN_REQUIRED))),
            @ApiResponse(responseCode = "404", description = "지정한 가이드라인 버전 없음",
                    content = @Content(schema = @Schema(implementation = OpenApiSchemas.ErrorEnvelope.class),
                            examples = @ExampleObject(name = "GUIDELINE_VERSION_NOT_FOUND", value = CareEnvironmentImportOpenApiExamples.VERSION_NOT_FOUND))),
            @ApiResponse(responseCode = "409", description = "미게시 버전 또는 환경 기준표가 이미 등록된 버전",
                    content = @Content(schema = @Schema(implementation = OpenApiSchemas.ErrorEnvelope.class),
                            examples = {@ExampleObject(name = "GUIDELINE_VERSION_NOT_PUBLISHED", value = CareEnvironmentImportOpenApiExamples.VERSION_NOT_PUBLISHED),
                                    @ExampleObject(name = "ENVIRONMENT_STANDARDS_ALREADY_IMPORTED", value = CareEnvironmentImportOpenApiExamples.ALREADY_IMPORTED)})),
            @ApiResponse(responseCode = "413", description = "서버의 multipart 업로드 한도 초과",
                    content = @Content(schema = @Schema(implementation = OpenApiSchemas.ErrorEnvelope.class),
                            examples = @ExampleObject(name = "FILE_TOO_LARGE", value = CareEnvironmentImportOpenApiExamples.FILE_TOO_LARGE)))
    })
    ResponseEntity<ApiResponseBody<CareEnvironmentImportResponse>> importEnvironments(
            @Parameter(description = "기존 게시 버전. CSV guideline_version과 정확히 일치", example = "1.2", required = true) String versionLabel,
            @Parameter(description = "검증은 DRY_RUN, 적재는 COMMIT", example = "DRY_RUN", required = true) CareGuidelineImportMode mode,
            @Parameter(description = "환경 기준표 CSV", required = true, schema = @Schema(type = "string", format = "binary")) MultipartFile environments,
            @Parameter(hidden = true) AuthUser authUser,
            @Parameter(hidden = true) HttpServletRequest request);
}
