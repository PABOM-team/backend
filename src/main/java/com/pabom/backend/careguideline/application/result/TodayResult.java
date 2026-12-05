package com.pabom.backend.careguideline.application.result;

import com.pabom.backend.record.domain.type.FeedingOutcome;
import com.pabom.backend.record.domain.type.RecordType;
import com.pabom.backend.record.presentation.response.FirstPhotoResponse;
import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import io.swagger.v3.oas.annotations.media.Schema;

public record TodayResult(
        LocalDate date,
        Summary summary,
        TodayEmptyReason emptyReason,
        NextUpcoming nextUpcoming,
        List<PetTasks> pets
) {
    public record Summary(int dueCount, int overdueCount, int needsResultCount,
            int doneCount, int skippedCount, int reportCount) {}

    public record NextUpcoming(Long routineId, Long petId, String itemCode, LocalDate dueDate) {}

    public record PetTasks(Long petId, String name, String speciesCommonName,
            Photo photo, String stageNotice, List<Task> tasks) {}

    public record Photo(Long fileId) {}

    @Schema(name = "TodayTask")
    public record Task(Long routineId, String itemCode, String itemName,
            TodayTaskStatus status, LocalDate dueDate, LocalDate originalDueDate, Integer overdueDays,
            String resultType, String unit,
            @Schema(nullable = true, description = "급여 먹이 이름. 완료 기록은 기록 detail.foodName, 루틴, 가이드라인 기본값 순으로 반환")
            String foodName,
            LastRecord lastRecord) {}

    public record LastRecord(Long recordId, RecordType recordType, OffsetDateTime occurredAt,
            FeedingOutcome outcome, BigDecimal value, String unit,
            @Schema(nullable = true) FirstPhotoResponse firstPhoto, int photoCount) {}
}
