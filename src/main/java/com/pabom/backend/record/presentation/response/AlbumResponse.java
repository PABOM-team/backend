package com.pabom.backend.record.presentation.response;

import com.pabom.backend.record.domain.type.FeedingOutcome;
import com.pabom.backend.record.domain.type.RecordType;
import com.pabom.backend.record.domain.type.TimePrecision;
import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;

public record AlbumResponse(Long petId, String petName, long totalCount, List<Item> items,
        @Schema(nullable = true) String nextCursor) {

    public record Item(Long recordId, String itemCode, String itemName, RecordType recordType,
            OffsetDateTime occurredAt, TimePrecision timePrecision, @Schema(nullable = true) FeedingOutcome outcome,
            @Schema(nullable = true) BigDecimal valueNum, @Schema(nullable = true) String unit,
            String detailSummary, @Schema(nullable = true) String memo, PhotoResponse photo) {}
}
