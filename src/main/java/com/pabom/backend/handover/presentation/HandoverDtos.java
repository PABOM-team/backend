package com.pabom.backend.handover.presentation;

import com.fasterxml.jackson.annotation.JsonUnwrapped;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import com.pabom.backend.global.web.StrictBooleanDeserializer;
import com.pabom.backend.global.web.StrictLongDeserializer;
import com.pabom.backend.careguideline.application.result.PetRoutineResult;
import com.pabom.backend.handover.domain.HandoverStatus;
import com.pabom.backend.pet.domain.entity.Pet.RegistrationSource;
import com.pabom.backend.pet.domain.type.Certainty;
import com.pabom.backend.pet.domain.type.Sex;
import com.pabom.backend.pet.presentation.response.PetResponse;
import com.pabom.backend.record.domain.type.CycleSource;
import com.pabom.backend.record.domain.type.FeedingOutcome;
import com.pabom.backend.record.domain.type.RecordType;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

public final class HandoverDtos {
    private HandoverDtos() {}

    public record CreateRequest(
            @NotNull UUID clientRequestId,
            @NotNull @Positive @JsonDeserialize(using = StrictLongDeserializer.class) Long petId,
            @Schema(description = "생략하거나 null이면 KST 오늘을 사용합니다. KST 오늘과 미래 날짜를 허용하며 미래 날짜의 상한은 없습니다.",
                    nullable = true) LocalDate handoverDate,
            @Valid @Schema(nullable = true) ShareRequest share,
            @Schema(defaultValue = "false", nullable = true) @JsonDeserialize(using = StrictBooleanDeserializer.class) Boolean shareSenderNickname,
            @NotNull @AssertTrue @Schema(allowableValues = "true")
            @JsonDeserialize(using = StrictBooleanDeserializer.class) Boolean consentAgreed) {}

    public record ShareRequest(
            @Schema(defaultValue = "true", nullable = true) @JsonDeserialize(using = StrictBooleanDeserializer.class) Boolean routines,
            @Schema(defaultValue = "14", allowableValues = {"0", "14", "28"}, nullable = true,
                    description = "0은 최근 기록 넘기지 않음, 14와 28은 KST 오늘을 포함한 공유 기간입니다. 생략 또는 null이면 14일입니다.")
             @JsonDeserialize(using = StrictLongDeserializer.class) Long recordDays,
            @Size(max = 10) @Schema(nullable = true, description = "중복 없는 사진첩 파일 ID. 기본 빈 배열.")
            @JsonDeserialize(contentUsing = StrictLongDeserializer.class) List<@NotNull @Positive Long> photoIds) {}

    public record AcceptRequest(
            @NotNull UUID clientRequestId,
            @Size(max = 20) @Schema(nullable = true, description = "기본 카드의 이름") String name,
            @Schema(nullable = true, description = "기본 카드의 부화일") LocalDate hatchedOn,
            @Schema(nullable = true, description = "기본 카드의 성장 단계 확실성") Certainty stageCertainty,
            @Positive @JsonDeserialize(using = StrictLongDeserializer.class) @Schema(nullable = true, description = "기본 카드의 성장 단계 ID. UNKNOWN이면 null.") Long lifeStageId,
            @Schema(nullable = true, description = "기본 카드의 인계일") LocalDate acquiredOn,
            @Schema(nullable = true, defaultValue = "true", description = "공유된 체크리스트가 있을 때 기본 true")
            @JsonDeserialize(using = StrictBooleanDeserializer.class) Boolean importRoutines) {}

    public record Created(String code, String url, HandoverStatus status, OffsetDateTime expiresAt,
            SnapshotPreview snapshotPreview) {}
    public record SnapshotPreview(@Schema(description = "미리보기에 표시되는 활성 루틴 수") int routinesCount,
            @Schema(description = "공유 기록 수. 기록이 없으면 0.") int historyCount, boolean hasPhoto, int photoCount) {}
    public enum CannotAcceptReason { LOGIN_REQUIRED, SELF, NOT_ACTIVE }

    @Schema(oneOf = {ActivePreview.class, InactivePreview.class})
    public sealed interface Preview permits ActivePreview, InactivePreview {}

    public record ActivePreview(String code, HandoverStatus status, OffsetDateTime expiresAt, LocalDate handoverDate,
            @Schema(nullable = true) String senderNickname, PreviewPet pet, @Schema(nullable = true) Photo photo,
            @Schema(nullable = true, description = "공유한 활성 루틴 목록. 체크리스트 미공유 시 null, 활성 루틴이 없으면 빈 배열.")
            List<PreviewRoutine> routines,
            int recordDays, int historyCount,
            @Schema(description = "기록 미공유 또는 공유 기간 내 기록 0건이면 빈 배열.") List<History> history,
            List<AlbumPhoto> photos,
            boolean canAccept, @Schema(nullable = true) CannotAcceptReason cannotAcceptReason) implements Preview {}

    public record InactivePreview(String code, HandoverStatus status, OffsetDateTime expiresAt,
            boolean canAccept, CannotAcceptReason cannotAcceptReason) implements Preview {}

    public record PreviewPet(String name, PreviewSpecies species, @Schema(nullable = true) String morph,
            @Schema(nullable = true) LocalDate hatchedOn, LifeStage lifeStage, Sex sex) {}
    public record PreviewSpecies(Long id, String commonName) {}
    public record LifeStage(@Schema(nullable = true) Long id, @Schema(nullable = true) String name, Certainty certainty) {}
    public record PreviewRoutine(String itemName, @Schema(nullable = true) Integer intervalDays,
            @Schema(nullable = true) String intervalText, @Schema(nullable = true) String reviewLabel,
            @Schema(nullable = true) String versionLabel) {}
    public record History(LocalDate date, OffsetDateTime occurredAt, String itemName, RecordType outcome,
            @Schema(nullable = true) FeedingOutcome feedingOutcome,
            @Schema(nullable = true) BigDecimal valueNum, @Schema(nullable = true) String unit) {}
    public record Photo(String url) {}
    public record AlbumPhoto(Long photoId, String url) {}

    public enum AcquisitionType { RECEIVED }


    public record AcceptedPet(@JsonUnwrapped PetResponse data, RegistrationSource registrationSource,
            AcquisitionType acquisitionType) {}
    public record AcceptedRoutine(@JsonUnwrapped PetRoutineResult data, Long id, CycleSource source) {}
    public record AcceptResponse(AcceptedPet pet, List<AcceptedRoutine> routines, boolean routinesImported) {}

    public record Sent(List<SentItem> items) {}
    public record SentItem(String code, @Schema(nullable = true) String url, SentPet pet,
            HandoverStatus status, LocalDate handoverDate, ShareSummary share, boolean shareSenderNickname,
            OffsetDateTime createdAt, OffsetDateTime expiresAt, long viewCount,
            @Schema(nullable = true) OffsetDateTime acceptedAt, @Schema(nullable = true) OffsetDateTime revokedAt) {}
    public record SentPet(Long id, String name, @Schema(nullable = true) String photoUrl) {}
    public record ShareSummary(boolean routines, int recordDays, int photoCount) {}
    public record Revoked(String code, HandoverStatus status, OffsetDateTime revokedAt) {}
}
