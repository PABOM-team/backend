package com.pabom.backend.handover.application;

import com.pabom.backend.handover.presentation.HandoverDtos;
import com.pabom.backend.pet.domain.type.Certainty;
import com.pabom.backend.record.domain.type.SkipReasonCode;
import com.pabom.backend.record.domain.type.TimePrecision;
import java.time.Instant;
import java.util.List;
import java.util.stream.Stream;

record HandoverSnapshot(HandoverDtos.PreviewPet pet, List<Long> morphIds, String customMorph,
        Certainty sexCertainty, Long representativeId, List<AlbumFile> photos, List<ChecklistItem> routines,
        List<RecordItem> history) {

    record AlbumFile(Long fileId, Instant date) {}
    record ChecklistItem(Long itemId, String itemCode, Long versionId, boolean active, String foodName,
            HandoverDtos.PreviewRoutine preview) {}
    record RecordItem(Long itemId, TimePrecision precision, SkipReasonCode skipReason, String detailJson, String memo,
            Long guidelineVersionId, String versionLabel, HandoverDtos.History preview) {}

    Stream<ChecklistItem> activeRoutines() {
        return Stream.ofNullable(routines).flatMap(List::stream).filter(ChecklistItem::active);
    }

    Stream<Long> fileIds() {
        return Stream.concat(Stream.ofNullable(representativeId), photos.stream().map(AlbumFile::fileId));
    }
}
