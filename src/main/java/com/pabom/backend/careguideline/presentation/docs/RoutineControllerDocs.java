package com.pabom.backend.careguideline.presentation.docs;

import static com.pabom.backend.careguideline.presentation.docs.RoutineOpenApiExamples.*;

import com.pabom.backend.careguideline.application.result.RoutineMutationResult;
import com.pabom.backend.careguideline.application.result.TodayResult;
import com.pabom.backend.careguideline.application.result.RoutineActionResult;
import com.pabom.backend.careguideline.application.result.RoutinePostponeResult;
import com.pabom.backend.careguideline.presentation.request.UpdateRoutineRequest;
import com.pabom.backend.careguideline.presentation.request.CompleteRoutineRequest;
import com.pabom.backend.careguideline.presentation.request.SkipRoutineRequest;
import com.pabom.backend.careguideline.presentation.request.PostponeRoutineRequest;
import com.pabom.backend.config.OpenApiSchemas;
import com.pabom.backend.config.SwaggerConfig;
import com.pabom.backend.global.response.ApiResponseBody;
import com.pabom.backend.global.security.AuthUser;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.ExampleObject;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import java.time.LocalDate;
import org.springframework.http.ResponseEntity;

@Tag(name = "Routine", description = "오늘 할 일 및 관리 루틴 API")
public interface RoutineControllerDocs {
    @Operation(summary = "오늘 할 일 조회",
            description = """
                    Asia/Seoul 날짜 기준으로 관리 주기마다 현재 회차를 계산합니다. 당일 기록이 있으면 기록 상태를 우선 표시합니다.
                    미완료 루틴은 예정일 당일 DUE, 1~6일 경과 시 OVERDUE로 표시합니다.
                    7일 이상 경과한 회차는 숨기고 새 회차가 시작되면 해당 회차로 대체합니다.
                    nextUpcoming은 조회일 이후 가장 가까운 반복 예정일이며, 같은 날짜라면 루틴 ID가 작은 항목을 반환합니다.
                    """,
            security = @SecurityRequirement(name = SwaggerConfig.AUTHORIZATION))
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "조회 성공", content = @Content(schema = @Schema(implementation = OpenApiSchemas.TodayEnvelope.class), examples = @ExampleObject(value = TODAY_SUCCESS))),
            @ApiResponse(responseCode = "401", description = "인증 오류", content = @Content(schema = @Schema(implementation = OpenApiSchemas.ErrorEnvelope.class), examples = {@ExampleObject(name="AUTH_REQUIRED",value=AUTH_REQUIRED), @ExampleObject(name="TOKEN_EXPIRED",value=TOKEN_EXPIRED), @ExampleObject(name="TOKEN_INVALID",value=TOKEN_INVALID), @ExampleObject(name="USER_WITHDRAWN",value=USER_WITHDRAWN)})),
            @ApiResponse(responseCode = "404", description = "개체 없음", content = @Content(schema = @Schema(implementation = OpenApiSchemas.ErrorEnvelope.class), examples = @ExampleObject(name="PET_NOT_FOUND",value=PET_NOT_FOUND)))
    })
    ResponseEntity<ApiResponseBody<TodayResult>> today(Long petId, LocalDate date,
            @Parameter(hidden = true) AuthUser authUser, @Parameter(hidden = true) HttpServletRequest request);

    @Operation(summary = "관리 루틴 수정", security = @SecurityRequirement(name = SwaggerConfig.AUTHORIZATION))
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "수정 성공", content = @Content(schema = @Schema(implementation = OpenApiSchemas.RoutineMutationEnvelope.class), examples = @ExampleObject(value = UPDATE_SUCCESS))),
            @ApiResponse(responseCode = "400", description = "검증 실패", content = @Content(schema = @Schema(implementation = OpenApiSchemas.ErrorEnvelope.class), examples = @ExampleObject(name="VALIDATION_FAILED",value=VALIDATION_FAILED))),
            @ApiResponse(responseCode = "401", description = "인증 오류", content = @Content(schema = @Schema(implementation = OpenApiSchemas.ErrorEnvelope.class), examples = {@ExampleObject(name="AUTH_REQUIRED",value=AUTH_REQUIRED), @ExampleObject(name="TOKEN_EXPIRED",value=TOKEN_EXPIRED), @ExampleObject(name="TOKEN_INVALID",value=TOKEN_INVALID), @ExampleObject(name="USER_WITHDRAWN",value=USER_WITHDRAWN)})),
            @ApiResponse(responseCode = "404", description = "루틴 없음", content = @Content(schema = @Schema(implementation = OpenApiSchemas.ErrorEnvelope.class), examples = @ExampleObject(name="ROUTINE_NOT_FOUND",value=ROUTINE_NOT_FOUND))),
            @ApiResponse(responseCode = "409", description = "상태 충돌", content = @Content(schema = @Schema(implementation = OpenApiSchemas.ErrorEnvelope.class), examples = {@ExampleObject(name="PET_NOT_ACTIVE",value=PET_NOT_ACTIVE), @ExampleObject(name="ROUTINE_START_DATE_LOCKED",value=ROUTINE_START_DATE_LOCKED)}))
    })
    ResponseEntity<ApiResponseBody<RoutineMutationResult>> update(Long routineId, AuthUser authUser,
            UpdateRoutineRequest body, HttpServletRequest request);

    @Operation(summary = "관리 루틴 기준표 초기화", security = @SecurityRequirement(name = SwaggerConfig.AUTHORIZATION))
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "초기화 성공", content = @Content(schema = @Schema(implementation = OpenApiSchemas.RoutineMutationEnvelope.class), examples = @ExampleObject(value = RESET_SUCCESS))),
            @ApiResponse(responseCode = "401", description = "인증 오류", content = @Content(schema = @Schema(implementation = OpenApiSchemas.ErrorEnvelope.class), examples = {@ExampleObject(name="AUTH_REQUIRED",value=AUTH_REQUIRED), @ExampleObject(name="TOKEN_EXPIRED",value=TOKEN_EXPIRED), @ExampleObject(name="TOKEN_INVALID",value=TOKEN_INVALID), @ExampleObject(name="USER_WITHDRAWN",value=USER_WITHDRAWN)})),
            @ApiResponse(responseCode = "404", description = "루틴 또는 기준표 없음", content = @Content(schema = @Schema(implementation = OpenApiSchemas.ErrorEnvelope.class), examples = {@ExampleObject(name="ROUTINE_NOT_FOUND",value=ROUTINE_NOT_FOUND), @ExampleObject(name="APPLICABLE_GUIDELINE_NOT_FOUND",value=APPLICABLE_GUIDELINE_NOT_FOUND), @ExampleObject(name="CARE_STANDARD_NOT_FOUND",value=CARE_STANDARD_NOT_FOUND)})),
            @ApiResponse(responseCode = "409", description = "상태 충돌", content = @Content(schema = @Schema(implementation = OpenApiSchemas.ErrorEnvelope.class), examples = {@ExampleObject(name="PET_NOT_ACTIVE",value=PET_NOT_ACTIVE), @ExampleObject(name="GUIDELINE_VERSION_CONFLICT",value=GUIDELINE_VERSION_CONFLICT)}))
    })
    ResponseEntity<ApiResponseBody<RoutineMutationResult>> reset(Long routineId, AuthUser authUser,
            HttpServletRequest request);

    @Operation(summary = "루틴 완료", description = "크레스티드 게코의 DIET 급여는 EATING_TRACE_FOUND, EATING_TRACE_NOT_FOUND, NOT_OBSERVED만 허용합니다. 레오파드 게코, 볼파이톤 및 크레스티드 게코의 INSECT 급여는 기존 결과값을 사용합니다. 저장 성공 시 서버가 EV-10을 기록합니다. 선택 uxDurationMs는 0~600000ms의 정수입니다. 기존 durationMs도 허용하며 둘 다 보내면 uxDurationMs를 사용합니다. 생략하거나 유효하지 않으면 duration_ms는 null이며 업무 저장은 진행됩니다. 멱등 재시도에는 이벤트를 추가하지 않습니다.", security = @SecurityRequirement(name = SwaggerConfig.AUTHORIZATION), requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true, content = @Content(schema = @Schema(implementation = CompleteRoutineRequest.class), examples = {
                    @ExampleObject(name = "크레스티드 게코 DIET 급여 완료", value = COMPLETE_REQUEST),
                    @ExampleObject(name = "수행 시간 포함", value = COMPLETE_REQUEST_WITH_DURATION)
            })))
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "완료 성공", content = @Content(schema = @Schema(implementation = OpenApiSchemas.RoutineActionEnvelope.class), examples = @ExampleObject(name = "크레스티드 게코 DIET 급여 완료", value = COMPLETE_SUCCESS))),
            @ApiResponse(responseCode = "400", description = "요청 검증 실패", content = @Content(schema = @Schema(implementation = OpenApiSchemas.ErrorEnvelope.class), examples = @ExampleObject(name = "VALIDATION_FAILED", value = COMPLETE_VALIDATION_FAILED))),
            @ApiResponse(responseCode = "401", description = "인증 실패", content = @Content(schema = @Schema(implementation = OpenApiSchemas.ErrorEnvelope.class), examples = {
                    @ExampleObject(name = "AUTH_REQUIRED", value = COMPLETE_AUTH_REQUIRED),
                    @ExampleObject(name = "TOKEN_INVALID", value = COMPLETE_TOKEN_INVALID),
                    @ExampleObject(name = "TOKEN_EXPIRED", value = COMPLETE_TOKEN_EXPIRED),
                    @ExampleObject(name = "USER_WITHDRAWN", value = COMPLETE_USER_WITHDRAWN)
            })),
            @ApiResponse(responseCode = "404", description = "루틴 없음", content = @Content(schema = @Schema(implementation = OpenApiSchemas.ErrorEnvelope.class), examples = @ExampleObject(name = "ROUTINE_NOT_FOUND", value = COMPLETE_ROUTINE_NOT_FOUND))),
            @ApiResponse(responseCode = "409", description = "중복 또는 상태 충돌", content = @Content(schema = @Schema(implementation = OpenApiSchemas.ErrorEnvelope.class), examples = {
                    @ExampleObject(name = "CLIENT_REQUEST_ID_REUSED", value = CLIENT_REQUEST_ID_REUSED),
                    @ExampleObject(name = "ROUTINE_NOT_ACTIVE", value = ROUTINE_NOT_ACTIVE),
                    @ExampleObject(name = "ROUTINE_ACTION_DUPLICATE", value = ROUTINE_ACTION_DUPLICATE),
                    @ExampleObject(name = "PET_NOT_ACTIVE", value = COMPLETE_PET_NOT_ACTIVE)
            })),
            @ApiResponse(responseCode = "422", description = "기록 규칙 검증 실패", content = @Content(schema = @Schema(implementation = OpenApiSchemas.ErrorEnvelope.class), examples = {
                    @ExampleObject(name = "OUTCOME_NOT_ALLOWED", value = COMPLETE_OUTCOME_NOT_ALLOWED),
                    @ExampleObject(name = "CARE_ITEM_INVALID", value = COMPLETE_CARE_ITEM_INVALID),
                    @ExampleObject(name = "VALUE_REQUIRED", value = COMPLETE_VALUE_REQUIRED),
                    @ExampleObject(name = "VALUE_OUT_OF_RANGE", value = COMPLETE_VALUE_OUT_OF_RANGE),
                    @ExampleObject(name = "MEMO_REQUIRED", value = COMPLETE_MEMO_REQUIRED),
                    @ExampleObject(name = "OCCURRED_AT_IN_FUTURE", value = COMPLETE_OCCURRED_AT_IN_FUTURE),
                    @ExampleObject(name = "OCCURRED_AT_TOO_OLD", value = COMPLETE_OCCURRED_AT_TOO_OLD),
                    @ExampleObject(name = "MEMO_CONTACT_NOT_ALLOWED", value = COMPLETE_MEMO_CONTACT_NOT_ALLOWED)
            }))
    })
    ResponseEntity<ApiResponseBody<RoutineActionResult>> complete(Long routineId, AuthUser authUser,
            CompleteRoutineRequest body, HttpServletRequest request);

    @Operation(summary = "루틴 건너뛰기", security = @SecurityRequirement(name = SwaggerConfig.AUTHORIZATION))
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "건너뛰기 성공", content = @Content(schema = @Schema(implementation = OpenApiSchemas.RoutineActionEnvelope.class))),
            @ApiResponse(responseCode = "400", description = "요청 검증 실패", content = @Content(schema = @Schema(implementation = OpenApiSchemas.ErrorEnvelope.class))),
            @ApiResponse(responseCode = "401", description = "인증 실패", content = @Content(schema = @Schema(implementation = OpenApiSchemas.ErrorEnvelope.class))),
            @ApiResponse(responseCode = "404", description = "루틴 없음", content = @Content(schema = @Schema(implementation = OpenApiSchemas.ErrorEnvelope.class))),
            @ApiResponse(responseCode = "409", description = "중복 또는 상태 충돌", content = @Content(schema = @Schema(implementation = OpenApiSchemas.ErrorEnvelope.class))),
            @ApiResponse(responseCode = "422", description = "날짜 검증 실패", content = @Content(schema = @Schema(implementation = OpenApiSchemas.ErrorEnvelope.class)))
    })
    ResponseEntity<ApiResponseBody<RoutineActionResult>> skip(Long routineId, AuthUser authUser,
            SkipRoutineRequest body, HttpServletRequest request);

    @Operation(summary = "루틴 미루기 또는 취소",
            description = """
                    postponeTo는 Asia/Seoul 기준 내일부터 29일 이내이며 현재 회차의 예정일보다 뒤여야 합니다.
                    지정일 전에는 미완료 항목을 표시하지 않고, 지정일부터 그 날짜를 기준으로 반복합니다.
                    postponeTo가 null이면 처음 미루기 직전의 예정일을 기준일로 복원하고 현재 회차의 예정일을 nextDueOn으로 반환합니다.
                    """,
            security = @SecurityRequirement(name = SwaggerConfig.AUTHORIZATION),
            requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true,
                    content = @Content(schema = @Schema(implementation = PostponeRoutineRequest.class), examples = {
                            @ExampleObject(name = "정상 미루기", value = POSTPONE_REQUEST),
                            @ExampleObject(name = "날짜 범위 위반", value = POSTPONE_DATE_INVALID_REQUEST),
                            @ExampleObject(name = "미루기 취소", value = POSTPONE_CANCEL_REQUEST)
                    })))
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "미루기 변경 성공", content = @Content(schema = @Schema(implementation = OpenApiSchemas.RoutinePostponeEnvelope.class), examples = {
                    @ExampleObject(name = "정상 미루기", value = POSTPONE_SUCCESS),
                    @ExampleObject(name = "반복 회차 이후 미루기 취소", value = POSTPONE_CANCEL_SUCCESS)
            })),
            @ApiResponse(responseCode = "400", description = "요청 검증 실패", content = @Content(schema = @Schema(implementation = OpenApiSchemas.ErrorEnvelope.class))),
            @ApiResponse(responseCode = "401", description = "인증 실패", content = @Content(schema = @Schema(implementation = OpenApiSchemas.ErrorEnvelope.class))),
            @ApiResponse(responseCode = "404", description = "루틴 없음", content = @Content(schema = @Schema(implementation = OpenApiSchemas.ErrorEnvelope.class))),
            @ApiResponse(responseCode = "409", description = "취소 또는 상태 충돌", content = @Content(schema = @Schema(implementation = OpenApiSchemas.ErrorEnvelope.class), examples = {
                    @ExampleObject(name = "POSTPONEMENT_NOT_FOUND", value = POSTPONEMENT_NOT_FOUND),
                    @ExampleObject(name = "POSTPONEMENT_CYCLE_COMPLETED", value = POSTPONEMENT_CYCLE_COMPLETED)
            })),
            @ApiResponse(responseCode = "422", description = "미루기 날짜 검증 실패", content = @Content(schema = @Schema(implementation = OpenApiSchemas.ErrorEnvelope.class), examples = @ExampleObject(name = "POSTPONE_DATE_INVALID", value = POSTPONE_DATE_INVALID)))
    })
    ResponseEntity<ApiResponseBody<RoutinePostponeResult>> postpone(Long routineId, AuthUser authUser,
            PostponeRoutineRequest body, HttpServletRequest request);
}
