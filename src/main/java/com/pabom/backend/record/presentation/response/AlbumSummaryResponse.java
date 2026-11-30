package com.pabom.backend.record.presentation.response;

import java.time.OffsetDateTime;
import java.util.List;

public record AlbumSummaryResponse(Long petId, long totalCount, long remainingCount, List<Item> items) {

    public record Item(Long recordId, String itemCode, String itemName, OffsetDateTime occurredAt,
            PhotoResponse photo) {}
}
