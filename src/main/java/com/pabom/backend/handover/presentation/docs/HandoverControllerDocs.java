package com.pabom.backend.handover.presentation.docs;

import com.pabom.backend.config.OpenApiSchemas;
import com.pabom.backend.config.SwaggerConfig;
import com.pabom.backend.global.response.ApiResponseBody;
import com.pabom.backend.global.security.AuthUser;
import com.pabom.backend.handover.domain.HandoverStatus;
import com.pabom.backend.handover.presentation.HandoverDtos.*;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.headers.Header;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.ExampleObject;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.parameters.RequestBody;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import static com.pabom.backend.handover.presentation.docs.HandoverOpenApiExamples.*;

@Tag(name = "Handover", description = "인계 카드 생성, 미리보기, 수락, 보낸 목록 및 취소")
public interface HandoverControllerDocs {

    @Operation(
            summary = "인계 카드 생성",
            description = "새 카드의 handoverDate가 KST 기준 과거이면 400 VALIDATION_FAILED를 반환합니다. 유효기간은 발급 시각부터 7일입니다. "
                    + "recordDays는 0(기록 미공유), 14, 28을 허용하며 생략 또는 null이면 14입니다. "
                    + "기록과 사진이 모두 없어도 생성되며 기록 0건이면 historyCount는 0입니다. routinesCount는 활성 루틴 수입니다.",
            security = @SecurityRequirement(name = SwaggerConfig.AUTHORIZATION),
            requestBody = @RequestBody(required = true, content = @Content(
                    mediaType = "application/json",
                    schema = @Schema(implementation = CreateRequest.class),
                    examples = {
                            @ExampleObject(name = "요청", value = CREATE),
                            @ExampleObject(name = "기록 미공유", value = CREATE_NO_HISTORY)
                    }
            ))
    )
    @ApiResponses({
            @ApiResponse(responseCode = "201", description = "인계 카드 생성 성공",
                    useReturnTypeSchema = true,
                    content = @Content(mediaType = "application/json", examples = {
                            @ExampleObject(name = "카드 생성", value = CREATED),
                            @ExampleObject(name = "공유 기록 0건", value = CREATED_EMPTY_HISTORY)
                    })),
            @ApiResponse(responseCode = "400", description = "잘못된 요청",
                    content = @Content(mediaType = "application/json",
                            schema = @Schema(implementation = OpenApiSchemas.ErrorEnvelope.class),
                            examples = {
                                    @ExampleObject(name = "VALIDATION_FAILED", value = VALIDATION_FAILED + COLLECTION_META)
                            })),
            @ApiResponse(responseCode = "401", description = "인증 실패",
                    content = @Content(mediaType = "application/json",
                            schema = @Schema(implementation = OpenApiSchemas.ErrorEnvelope.class),
                            examples = {
                                    @ExampleObject(name = "AUTH_REQUIRED", value = AUTH_REQUIRED + COLLECTION_META),
                                    @ExampleObject(name = "TOKEN_INVALID", value = TOKEN_INVALID + COLLECTION_META),
                                    @ExampleObject(name = "TOKEN_EXPIRED", value = TOKEN_EXPIRED + COLLECTION_META),
                                    @ExampleObject(name = "USER_WITHDRAWN", value = USER_WITHDRAWN + COLLECTION_META)
                            })),
            @ApiResponse(responseCode = "403", description = "필수 약관 동의 필요",
                    content = @Content(mediaType = "application/json",
                            schema = @Schema(implementation = OpenApiSchemas.ErrorEnvelope.class),
                            examples = {
                                    @ExampleObject(name = "TERMS_NOT_AGREED", value = TERMS_NOT_AGREED + COLLECTION_META)
                            })),
            @ApiResponse(responseCode = "404", description = "리소스 없음",
                    content = @Content(mediaType = "application/json",
                            schema = @Schema(implementation = OpenApiSchemas.ErrorEnvelope.class),
                            examples = {
                                    @ExampleObject(name = "PET_NOT_FOUND", value = PET_NOT_FOUND + COLLECTION_META)
                            })),
            @ApiResponse(responseCode = "409", description = "상태 충돌",
                    content = @Content(mediaType = "application/json",
                            schema = @Schema(implementation = OpenApiSchemas.ErrorEnvelope.class),
                            examples = {
                                    @ExampleObject(name = "GUIDELINE_VERSION_CONFLICT", value = GUIDELINE_VERSION_CONFLICT + COLLECTION_META)
                            })),
            @ApiResponse(responseCode = "422", description = "요청 처리 불가",
                    content = @Content(mediaType = "application/json",
                            schema = @Schema(implementation = OpenApiSchemas.ErrorEnvelope.class),
                            examples = {
                                    @ExampleObject(name = "CARE_STANDARD_DATA_MISSING", value = CARE_STANDARD_DATA_MISSING + COLLECTION_META)
                            })),
            @ApiResponse(responseCode = "500", description = "서버 내부 오류",
                    content = @Content(mediaType = "application/json",
                            schema = @Schema(implementation = OpenApiSchemas.ErrorEnvelope.class),
                            examples = {
                                    @ExampleObject(name = "INTERNAL_SERVER_ERROR", value = INTERNAL_SERVER_ERROR + COLLECTION_META)
                            }))
    })
    ApiResponseBody<Created> create(
            CreateRequest body,
            @Parameter(hidden = true) AuthUser user,
            HttpServletRequest request
    );

    @Operation(
            summary = "인계 카드 미리보기",
            description = "Bearer 인증은 선택입니다. 종료 카드에는 상태만 제공됩니다. "
                    + "공유 체크리스트에는 활성 루틴만 표시되며, 활성 루틴이 없으면 빈 배열, 미공유 시 null입니다. "
                    + "기록 미공유 또는 기간 내 기록 0건이면 history는 빈 배열이고 historyCount는 0입니다."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "인계 카드 미리보기 성공",
                    useReturnTypeSchema = true,
                    headers = {
                            @Header(name = "Cache-Control", schema = @Schema(type = "string", example = "no-store")),
                            @Header(name = "X-Robots-Tag", schema = @Schema(type = "string", example = "noindex"))
                    },
                    content = @Content(mediaType = "application/json", examples = {
                            @ExampleObject(name = "비로그인", value = PREVIEW),
                            @ExampleObject(name = "로그인", value = PREVIEW_SIGNED_IN),
                            @ExampleObject(name = "공유 옵션 해제", value = PREVIEW_PRIVATE),
                            @ExampleObject(name = "기록 미공유 및 활성 루틴 0개", value = PREVIEW_NO_HISTORY),
                            @ExampleObject(name = "보낸 사람", value = PREVIEW_SELF),
                            @ExampleObject(name = "만료", value = INACTIVE),
                            @ExampleObject(name = "취소됨", value = PREVIEW_REVOKED),
                            @ExampleObject(name = "수락 완료", value = PREVIEW_ACCEPTED)
                    })),
            @ApiResponse(responseCode = "404", description = "리소스 없음",
                    content = @Content(mediaType = "application/json",
                            schema = @Schema(implementation = OpenApiSchemas.ErrorEnvelope.class),
                            examples = {
                                    @ExampleObject(name = "HANDOVER_NOT_FOUND", value = HANDOVER_NOT_FOUND + CARD_META)
                            })),
            @ApiResponse(responseCode = "429", description = "조회 제한 초과",
                    content = @Content(mediaType = "application/json",
                            schema = @Schema(implementation = OpenApiSchemas.ErrorEnvelope.class),
                            examples = {
                                    @ExampleObject(name = "RATE_LIMITED", value = RATE_LIMITED + CARD_META)
                            })),
            @ApiResponse(responseCode = "500", description = "서버 내부 오류",
                    content = @Content(mediaType = "application/json",
                            schema = @Schema(implementation = OpenApiSchemas.ErrorEnvelope.class),
                            examples = {
                                    @ExampleObject(name = "INTERNAL_SERVER_ERROR", value = INTERNAL_SERVER_ERROR + CARD_META)
                            }))
    })
    ApiResponseBody<Preview> preview(
            @Parameter(description = "대소문자를 구분하는 12자리 인계 코드", example = CODE) String code,
            @Parameter(hidden = true) AuthUser user,
            HttpServletRequest request,
            HttpServletResponse response
    );

    @Operation(
            summary = "인계 카드 수락 및 개체 등록",
            description = "공유 기록이 없어도 개체를 등록합니다. 체크리스트를 가져오면 비활성 루틴도 원래 상태로 인계되며 예정일은 생성하지 않습니다.",
            security = @SecurityRequirement(name = SwaggerConfig.AUTHORIZATION),
            requestBody = @RequestBody(required = true, content = @Content(
                    mediaType = "application/json",
                    schema = @Schema(implementation = AcceptRequest.class),
                    examples = @ExampleObject(name = "요청", value = ACCEPT)
            ))
    )
    @ApiResponses({
            @ApiResponse(responseCode = "201", description = "인계 카드 수락 및 개체 등록 성공",
                    useReturnTypeSchema = true,
                    content = @Content(mediaType = "application/json", examples = {
                            @ExampleObject(name = "체크리스트 가져오기", value = ACCEPTED),
                            @ExampleObject(name = "가이드라인 자동 생성", value = ACCEPTED_GUIDELINE)
                    })),
            @ApiResponse(responseCode = "400", description = "잘못된 요청",
                    content = @Content(mediaType = "application/json",
                            schema = @Schema(implementation = OpenApiSchemas.ErrorEnvelope.class),
                            examples = {
                                    @ExampleObject(name = "VALIDATION_FAILED", value = VALIDATION_FAILED + ACCEPT_META),
                                    @ExampleObject(name = "PET_NAME_INVALID", value = PET_NAME_INVALID + ACCEPT_META),
                                    @ExampleObject(name = "HATCHED_AT_INVALID", value = HATCHED_AT_INVALID + ACCEPT_META),
                                    @ExampleObject(name = "ADOPTED_AT_INVALID", value = ADOPTED_AT_INVALID + ACCEPT_META),
                                    @ExampleObject(name = "MORPH_INVALID", value = MORPH_INVALID + ACCEPT_META)
                            })),
            @ApiResponse(responseCode = "401", description = "인증 실패",
                    content = @Content(mediaType = "application/json",
                            schema = @Schema(implementation = OpenApiSchemas.ErrorEnvelope.class),
                            examples = {
                                    @ExampleObject(name = "AUTH_REQUIRED", value = AUTH_REQUIRED + ACCEPT_META),
                                    @ExampleObject(name = "TOKEN_INVALID", value = TOKEN_INVALID + ACCEPT_META),
                                    @ExampleObject(name = "TOKEN_EXPIRED", value = TOKEN_EXPIRED + ACCEPT_META),
                                    @ExampleObject(name = "USER_WITHDRAWN", value = USER_WITHDRAWN + ACCEPT_META)
                            })),
            @ApiResponse(responseCode = "403", description = "필수 약관 동의 필요",
                    content = @Content(mediaType = "application/json",
                            schema = @Schema(implementation = OpenApiSchemas.ErrorEnvelope.class),
                            examples = {
                                    @ExampleObject(name = "TERMS_NOT_AGREED", value = TERMS_NOT_AGREED + ACCEPT_META)
                            })),
            @ApiResponse(responseCode = "404", description = "리소스 없음",
                    content = @Content(mediaType = "application/json",
                            schema = @Schema(implementation = OpenApiSchemas.ErrorEnvelope.class),
                            examples = {
                                    @ExampleObject(name = "HANDOVER_NOT_FOUND", value = HANDOVER_NOT_FOUND + ACCEPT_META)
                            })),
            @ApiResponse(responseCode = "409", description = "상태 충돌",
                    content = @Content(mediaType = "application/json",
                            schema = @Schema(implementation = OpenApiSchemas.ErrorEnvelope.class),
                            examples = {
                                    @ExampleObject(name = "GUIDELINE_VERSION_CONFLICT", value = GUIDELINE_VERSION_CONFLICT + ACCEPT_META),
                                    @ExampleObject(name = "HANDOVER_NOT_ACTIVE", value = HANDOVER_NOT_ACTIVE + ACCEPT_META),
                                    @ExampleObject(name = "HANDOVER_ALREADY_ACCEPTED", value = HANDOVER_ALREADY_ACCEPTED + ACCEPT_META)
                            })),
            @ApiResponse(responseCode = "422", description = "요청 처리 불가",
                    content = @Content(mediaType = "application/json",
                            schema = @Schema(implementation = OpenApiSchemas.ErrorEnvelope.class),
                            examples = {
                                    @ExampleObject(name = "STAGE_REQUIRED", value = STAGE_REQUIRED + ACCEPT_META),
                                    @ExampleObject(name = "LIFE_STAGE_INVALID", value = LIFE_STAGE_INVALID + ACCEPT_META),
                                    @ExampleObject(name = "CARE_STANDARD_DATA_MISSING", value = CARE_STANDARD_DATA_MISSING + ACCEPT_META)
                            })),
            @ApiResponse(responseCode = "500", description = "서버 내부 오류",
                    content = @Content(mediaType = "application/json",
                            schema = @Schema(implementation = OpenApiSchemas.ErrorEnvelope.class),
                            examples = {
                                    @ExampleObject(name = "INTERNAL_SERVER_ERROR", value = INTERNAL_SERVER_ERROR + ACCEPT_META)
                            }))
    })
    ApiResponseBody<AcceptResponse> accept(
            @Parameter(description = "대소문자를 구분하는 12자리 인계 코드", example = CODE) String code,
            AcceptRequest body,
            @Parameter(hidden = true) AuthUser user,
            HttpServletRequest request
    );

    @Operation(
            summary = "보낸 인계 카드 목록",
            description = "share.recordDays는 발급 시 선택한 기록 공유 기간이며 0은 기록 미공유입니다.",
            security = @SecurityRequirement(name = SwaggerConfig.AUTHORIZATION)
    )
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "보낸 카드 목록 조회 성공",
                    useReturnTypeSchema = true,
                    content = @Content(mediaType = "application/json", examples = {
                            @ExampleObject(name = "보낸 카드", value = SENT),
                            @ExampleObject(name = "빈 목록", value = EMPTY_SENT)
                    })),
            @ApiResponse(responseCode = "400", description = "잘못된 요청",
                    content = @Content(mediaType = "application/json",
                            schema = @Schema(implementation = OpenApiSchemas.ErrorEnvelope.class),
                            examples = {
                                    @ExampleObject(name = "VALIDATION_FAILED", value = VALIDATION_FAILED + COLLECTION_META)
                            })),
            @ApiResponse(responseCode = "401", description = "인증 실패",
                    content = @Content(mediaType = "application/json",
                            schema = @Schema(implementation = OpenApiSchemas.ErrorEnvelope.class),
                            examples = {
                                    @ExampleObject(name = "AUTH_REQUIRED", value = AUTH_REQUIRED + COLLECTION_META),
                                    @ExampleObject(name = "TOKEN_INVALID", value = TOKEN_INVALID + COLLECTION_META),
                                    @ExampleObject(name = "TOKEN_EXPIRED", value = TOKEN_EXPIRED + COLLECTION_META),
                                    @ExampleObject(name = "USER_WITHDRAWN", value = USER_WITHDRAWN + COLLECTION_META)
                            })),
            @ApiResponse(responseCode = "403", description = "필수 약관 동의 필요",
                    content = @Content(mediaType = "application/json",
                            schema = @Schema(implementation = OpenApiSchemas.ErrorEnvelope.class),
                            examples = {
                                    @ExampleObject(name = "TERMS_NOT_AGREED", value = TERMS_NOT_AGREED + COLLECTION_META)
                            })),
            @ApiResponse(responseCode = "500", description = "서버 내부 오류",
                    content = @Content(mediaType = "application/json",
                            schema = @Schema(implementation = OpenApiSchemas.ErrorEnvelope.class),
                            examples = {
                                    @ExampleObject(name = "INTERNAL_SERVER_ERROR", value = INTERNAL_SERVER_ERROR + COLLECTION_META)
                            }))
    })
    ApiResponseBody<Sent> list(
            @Parameter(description = "상태 필터. 생략하면 전체 조회합니다.") HandoverStatus status,
            @Parameter(hidden = true) AuthUser user,
            HttpServletRequest request
    );

    @Operation(
            summary = "인계 카드 취소",
            security = @SecurityRequirement(name = SwaggerConfig.AUTHORIZATION)
    )
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "인계 카드 취소 성공",
                    useReturnTypeSchema = true,
                    content = @Content(mediaType = "application/json", examples = {
                            @ExampleObject(name = "취소 완료", value = REVOKED)
                    })),
            @ApiResponse(responseCode = "401", description = "인증 실패",
                    content = @Content(mediaType = "application/json",
                            schema = @Schema(implementation = OpenApiSchemas.ErrorEnvelope.class),
                            examples = {
                                    @ExampleObject(name = "AUTH_REQUIRED", value = AUTH_REQUIRED + CARD_META),
                                    @ExampleObject(name = "TOKEN_INVALID", value = TOKEN_INVALID + CARD_META),
                                    @ExampleObject(name = "TOKEN_EXPIRED", value = TOKEN_EXPIRED + CARD_META),
                                    @ExampleObject(name = "USER_WITHDRAWN", value = USER_WITHDRAWN + CARD_META)
                            })),
            @ApiResponse(responseCode = "403", description = "필수 약관 동의 필요",
                    content = @Content(mediaType = "application/json",
                            schema = @Schema(implementation = OpenApiSchemas.ErrorEnvelope.class),
                            examples = {
                                    @ExampleObject(name = "TERMS_NOT_AGREED", value = TERMS_NOT_AGREED + CARD_META)
                            })),
            @ApiResponse(responseCode = "404", description = "리소스 없음",
                    content = @Content(mediaType = "application/json",
                            schema = @Schema(implementation = OpenApiSchemas.ErrorEnvelope.class),
                            examples = {
                                    @ExampleObject(name = "HANDOVER_NOT_FOUND", value = HANDOVER_NOT_FOUND + CARD_META)
                            })),
            @ApiResponse(responseCode = "409", description = "상태 충돌",
                    content = @Content(mediaType = "application/json",
                            schema = @Schema(implementation = OpenApiSchemas.ErrorEnvelope.class),
                            examples = {
                                    @ExampleObject(name = "HANDOVER_NOT_ACTIVE", value = HANDOVER_NOT_ACTIVE + CARD_META)
                            })),
            @ApiResponse(responseCode = "500", description = "서버 내부 오류",
                    content = @Content(mediaType = "application/json",
                            schema = @Schema(implementation = OpenApiSchemas.ErrorEnvelope.class),
                            examples = {
                                    @ExampleObject(name = "INTERNAL_SERVER_ERROR", value = INTERNAL_SERVER_ERROR + CARD_META)
                            }))
    })
    ApiResponseBody<Revoked> revoke(
            @Parameter(description = "대소문자를 구분하는 12자리 인계 코드", example = CODE) String code,
            @Parameter(hidden = true) AuthUser user,
            HttpServletRequest request
    );
}
