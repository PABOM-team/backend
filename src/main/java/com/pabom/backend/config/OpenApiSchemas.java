package com.pabom.backend.config;

import com.pabom.backend.auth.presentation.response.OAuthLoginResponse;
import com.pabom.backend.global.response.ResultType;
import com.pabom.backend.file.application.service.PhotoUsageService;
import com.pabom.backend.notification.presentation.response.NotificationSettingResponse;
import com.pabom.backend.notification.presentation.response.PushTestResponse;
import com.pabom.backend.pet.presentation.response.PetResponse;
import com.pabom.backend.pet.presentation.response.PetListResponse;
import com.pabom.backend.species.presentation.response.MorphResponse;
import com.pabom.backend.species.presentation.response.SpeciesResponse;
import com.pabom.backend.user.presentation.response.UserProfileResponse;
import com.pabom.backend.record.presentation.response.AlbumResponse;
import com.pabom.backend.record.presentation.response.AlbumSummaryResponse;
import com.pabom.backend.record.presentation.response.*;
import com.pabom.backend.careguideline.presentation.response.CareEnvironmentImportResponse;
import com.pabom.backend.careguideline.presentation.response.CareGuidelineImportResponse;
import com.pabom.backend.careguideline.application.result.SpeciesCareStandardsResult;
import com.pabom.backend.careguideline.application.result.PetRoutineResult;
import com.pabom.backend.careguideline.application.result.TodayResult;
import com.pabom.backend.careguideline.application.result.RoutineMutationResult;
import com.pabom.backend.careguideline.application.result.RoutineActionResult;
import com.pabom.backend.careguideline.application.result.RoutinePostponeResult;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.LocalDateTime;
import java.util.List;

/** Documentation-only concrete response types for generic ApiResponseBody payloads. */
public final class OpenApiSchemas {

    public record PetPhotosEnvelope(ResultType resultType, PetPhotosSuccess success,
            @Schema(nullable = true) ErrorData error, MetaData meta) {}
    public record PetPhotosSuccess(PetPhotosResponse data) {}

    public record PetPhotosSummaryEnvelope(ResultType resultType, PetPhotosSummarySuccess success,
            @Schema(nullable = true) ErrorData error, MetaData meta) {}
    public record PetPhotosSummarySuccess(PetPhotosResponse.Summary data) {}

    public record PhotoUsageEnvelope(ResultType resultType, PhotoUsageSuccess success,
            @Schema(nullable = true) ErrorData error, MetaData meta) {}
    public record PhotoUsageSuccess(PhotoUsageService.Usage data) {}

    private OpenApiSchemas() {
    }

    @Schema(name = "SpeciesListApiResponse")
    public record SpeciesListEnvelope(
            @Schema(example = "SUCCESS") ResultType resultType,
            SpeciesListSuccess success,
            @Schema(nullable = true) ErrorData error,
            MetaData meta
    ) {
    }

    public record SpeciesListSuccess(List<SpeciesResponse> data) {
    }

    @Schema(name = "MorphListApiResponse")
    public record MorphListEnvelope(
            @Schema(example = "SUCCESS") ResultType resultType,
            MorphListSuccess success,
            @Schema(nullable = true) ErrorData error,
            MetaData meta
    ) {
    }

    public record MorphListSuccess(List<MorphResponse> data) {
    }

    @Schema(name = "PetApiResponse")
    public record PetEnvelope(
            @Schema(example = "SUCCESS") ResultType resultType,
            PetSuccess success,
            @Schema(nullable = true) ErrorData error,
            MetaData meta
    ) {
    }

    public record PetSuccess(PetResponse data) {
    }

    @Schema(name = "PetListApiResponse")
    public record PetListEnvelope(
            @Schema(example = "SUCCESS") ResultType resultType,
            PetListSuccess success,
            @Schema(nullable = true) ErrorData error,
            MetaData meta
    ) {
    }

    public record PetListSuccess(List<PetListResponse> data) {
    }

    @Schema(name = "UserProfileApiResponse")
    public record UserProfileEnvelope(
            @Schema(example = "SUCCESS") ResultType resultType,
            UserProfileSuccess success,
            @Schema(nullable = true) ErrorData error,
            MetaData meta
    ) {
    }

    public record UserProfileSuccess(UserProfileResponse data) {
    }

    public record AlbumSummaryResponseEnvelope(ResultType resultType, AlbumSummaryResponseSuccess success,
            @Schema(nullable = true) ErrorData error, MetaData meta) {}
    public record AlbumSummaryResponseSuccess(AlbumSummaryResponse data) {}

    public record AlbumResponseEnvelope(ResultType resultType, AlbumResponseSuccess success,
            @Schema(nullable = true) ErrorData error, MetaData meta) {}
    public record AlbumResponseSuccess(AlbumResponse data) {}

    @Schema(name = "RecordListApiResponse")
    public record RecordListEnvelope(ResultType resultType, RecordListSuccess success,
            @Schema(nullable = true) ErrorData error, MetaData meta) {}
    public record RecordListSuccess(RecordListResponse data) {}

    @Schema(name = "RecordMutationApiResponse")
    public record RecordMutationEnvelope(ResultType resultType, RecordMutationSuccess success,
            @Schema(nullable = true) ErrorData error, MetaData meta) {}
    public record RecordMutationSuccess(RecordMutationResponse data) {}

    @Schema(name = "RecordDetailApiResponse")
    public record RecordDetailEnvelope(ResultType resultType, RecordDetailSuccess success,
            @Schema(nullable = true) ErrorData error, MetaData meta) {}
    public record RecordDetailSuccess(RecordDetailResponse data) {}

    @Schema(name = "DeleteRecordApiResponse")
    public record DeleteRecordEnvelope(ResultType resultType, DeleteRecordSuccess success,
            @Schema(nullable = true) ErrorData error, MetaData meta) {}
    public record DeleteRecordSuccess(DeleteRecordResponse data) {}

    @Schema(name = "CareGuidelineImportApiResponse")
    public record CareGuidelineImportEnvelope(ResultType resultType, CareGuidelineImportSuccess success,
            @Schema(nullable = true) ErrorData error, MetaData meta) {}
    public record CareGuidelineImportSuccess(CareGuidelineImportResponse data) {}

    @Schema(name = "CareEnvironmentImportApiResponse")
    public record CareEnvironmentImportEnvelope(ResultType resultType, CareEnvironmentImportSuccess success,
            @Schema(nullable = true) ErrorData error, MetaData meta) {}
    public record CareEnvironmentImportSuccess(CareEnvironmentImportResponse data) {}

    @Schema(name = "SpeciesCareStandardsApiResponse")
    public record SpeciesCareStandardsEnvelope(ResultType resultType, SpeciesCareStandardsSuccess success,
            @Schema(nullable = true) ErrorData error, MetaData meta) {}
    public record SpeciesCareStandardsSuccess(SpeciesCareStandardsResult data) {}

    @Schema(name = "PetRoutineListApiResponse")
    public record PetRoutineListEnvelope(ResultType resultType, PetRoutineListSuccess success,
            @Schema(nullable = true) ErrorData error, MetaData meta) {}
    public record PetRoutineListSuccess(List<PetRoutineResult> data) {}

    @Schema(name = "TodayApiResponse")
    public record TodayEnvelope(ResultType resultType, TodaySuccess success,
            @Schema(nullable = true) ErrorData error, MetaData meta) {}
    public record TodaySuccess(TodayResult data) {}

    @Schema(name = "RoutineMutationApiResponse")
    public record RoutineMutationEnvelope(ResultType resultType, RoutineMutationSuccess success,
            @Schema(nullable = true) ErrorData error, MetaData meta) {}
    public record RoutineMutationSuccess(RoutineMutationResult data) {}

    @Schema(name = "RoutineActionApiResponse")
    public record RoutineActionEnvelope(ResultType resultType, RoutineActionSuccess success,
            @Schema(nullable = true) ErrorData error, MetaData meta) {}
    public record RoutineActionSuccess(RoutineActionResult data) {}

    @Schema(name = "RoutinePostponeApiResponse")
    public record RoutinePostponeEnvelope(ResultType resultType, RoutinePostponeSuccess success,
            @Schema(nullable = true) ErrorData error, MetaData meta) {}
    public record RoutinePostponeSuccess(RoutinePostponeResult data) {}

    @Schema(name = "OAuthLoginApiResponse")
    public record OAuthLoginEnvelope(
            @Schema(example = "SUCCESS") ResultType resultType,
            OAuthLoginSuccess success,
            @Schema(nullable = true) ErrorData error,
            MetaData meta
    ) {
    }

    public record OAuthLoginSuccess(OAuthLoginResponse data) {
    }

    @Schema(name = "NotificationSettingApiResponse")
    public record NotificationSettingEnvelope(@Schema(example = "SUCCESS") ResultType resultType,
            NotificationSettingSuccess success, @Schema(nullable = true) ErrorData error, MetaData meta) {}
    public record NotificationSettingSuccess(NotificationSettingResponse data) {}

    @Schema(name = "PushTestApiResponse")
    public record PushTestEnvelope(@Schema(example = "SUCCESS") ResultType resultType,
            PushTestSuccess success, @Schema(nullable = true) ErrorData error, MetaData meta) {}
    public record PushTestSuccess(PushTestResponse data) {}

    @Schema(name = "ErrorApiResponse")
    public record ErrorEnvelope(
            @Schema(example = "FAIL") ResultType resultType,
            @Schema(nullable = true) Object success,
            ErrorData error,
            MetaData meta
    ) {
    }

    public record ErrorData(
            @Schema(description = "오류 코드", example = "VALIDATION_FAILED") String code,
            @Schema(description = "오류 메시지", example = "요청값이 누락되었거나 올바르지 않습니다.") String message,
            @Schema(description = "추가 오류 정보", nullable = true) Object details
    ) {
    }

    public record MetaData(
            @Schema(description = "UTC 응답 시각. ApiResponseBody의 LocalDateTime 직렬화 형식",
                    example = "2026-10-18T07:52:18.222", type = "string", format = "date-time")
            LocalDateTime timestamp,
            @Schema(description = "요청 경로", example = "/api/v1/pets") String path
    ) {
    }
}
