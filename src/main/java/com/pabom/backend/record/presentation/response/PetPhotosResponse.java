package com.pabom.backend.record.presentation.response;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.OffsetDateTime;
import java.util.List;

public record PetPhotosResponse(List<Item> items, @Schema(nullable = true) String nextCursor) {

    public enum ItemType { RECORD, HANDOVER }

    public record Item(ItemType itemType, @Schema(nullable = true) Long recordId, OffsetDateTime date, String kind,
            String kindLabel, @Schema(nullable = true) String memo, List<Photo> photos,
            @JsonInclude(JsonInclude.Include.NON_NULL) Long itemId) {}

    public record Photo(Long photoId, String url, @Schema(nullable = true) Integer width,
            @Schema(nullable = true) Integer height, int order) {}

    public record Summary(long totalPhotoCount, long totalItemCount, List<Recent> recent, List<Kind> kinds) {}

    public record Recent(Long photoId, String url, Long itemId) {}

    public record Kind(String kind, String label, long photoCount, long itemCount) {}
}
