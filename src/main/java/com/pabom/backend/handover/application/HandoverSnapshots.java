package com.pabom.backend.handover.application;

import com.pabom.backend.auth.domain.error.AuthErrorCode;
import com.pabom.backend.careguideline.application.result.PetRoutineResult;
import com.pabom.backend.careguideline.application.service.PetRoutineQueryService;
import com.pabom.backend.careguideline.application.service.RoutineDueDateCalculator;
import com.pabom.backend.file.domain.entity.File;
import com.pabom.backend.file.domain.type.FilePurpose;
import com.pabom.backend.file.domain.type.FileStatus;
import com.pabom.backend.file.infrastructure.persistence.FileJpaRepository;
import com.pabom.backend.global.error.BusinessException;
import com.pabom.backend.handover.presentation.HandoverDtos.*;
import com.pabom.backend.pet.domain.entity.Pet;
import com.pabom.backend.record.application.service.RecordService;
import com.pabom.backend.record.domain.entity.CareItem;
import com.pabom.backend.record.domain.entity.CareRecord;
import com.pabom.backend.record.domain.entity.Routine;
import com.pabom.backend.record.infrastructure.persistence.CareItemJpaRepository;
import com.pabom.backend.record.infrastructure.persistence.CareRecordJpaRepository;
import com.pabom.backend.record.infrastructure.persistence.RoutineJpaRepository;
import com.pabom.backend.species.domain.entity.LifeStage;
import com.pabom.backend.species.domain.entity.Morph;
import com.pabom.backend.species.domain.repository.LifeStageRepository;
import com.pabom.backend.species.domain.repository.SpeciesRepository;
import java.time.Instant;
import java.time.ZoneId;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
class HandoverSnapshots {
    static final ZoneId ZONE = ZoneId.of("Asia/Seoul");
    private final FileJpaRepository files;
    private final CareRecordJpaRepository records;
    private final CareItemJpaRepository items;
    private final RoutineJpaRepository routines;
    private final PetRoutineQueryService routineQuery;
    private final RoutineDueDateCalculator dueDates;
    private final SpeciesRepository species;
    private final LifeStageRepository stages;

    HandoverSnapshot capture(Pet pet, boolean shareRoutines, int recordDays, List<Long> selected, Instant now) {
        Long userId = pet.getUserId();
        var photos = album(pet, selected);
        Long representative = pet.getPhotoFileId();
        if (representative != null) {
            files.findAccessibleForUpdate(representative, userId, FileStatus.DELETED)
                    .filter(file -> file.getPurpose() == FilePurpose.PET_PHOTO)
                    .orElseThrow(() -> new BusinessException(AuthErrorCode.VALIDATION_FAILED));
        }
        return new HandoverSnapshot(previewPet(pet), pet.getMorphs().stream().map(Morph::getId).toList(),
                pet.getCustomMorph(), pet.getSexCertainty(), representative, photos,
                shareRoutines ? checklist(pet) : null, captureHistory(pet, recordDays, now));
    }

    private List<HandoverSnapshot.RecordItem> captureHistory(Pet pet, int recordDays, Instant now) {
        if (recordDays == 0) return List.of();

        var today = dueDates.toServiceDate(now);
        var from = today.minusDays(recordDays - 1L).atStartOfDay(ZONE).toInstant();
        var until = today.plusDays(1).atStartOfDay(ZONE).toInstant();
        var history = records.findByUserIdAndPetIdAndDeletedAtIsNullAndOccurredAtGreaterThanEqualAndOccurredAtLessThanOrderByOccurredAtDescIdDesc(
                pet.getUserId(), pet.getId(), from, until);
        if (history.isEmpty()) return List.of();

        Map<Long, CareItem> itemMap = items.findAllById(history.stream().map(CareRecord::getCareItemId).distinct().toList())
                .stream().collect(Collectors.toMap(CareItem::getId, Function.identity()));
        return history.stream().map(record -> history(record, itemMap.get(record.getCareItemId()))).toList();
    }

    private PreviewPet previewPet(Pet pet) {
        var catalog = species.findById(pet.getSpeciesId()).orElseThrow();
        String morph = Stream.concat(pet.getMorphs().stream().map(Morph::getName),
                Stream.ofNullable(pet.getCustomMorph())).collect(Collectors.joining(", "));
        String stageName = pet.getLifeStageId() == null ? null
                : stages.findAllById(List.of(pet.getLifeStageId())).stream().findFirst().map(LifeStage::getName).orElse(null);
        return new PreviewPet(pet.getName(), new PreviewSpecies(catalog.getId(), catalog.getCommonName()),
                morph.isEmpty() ? null : morph, pet.getHatchedAt(),
                new com.pabom.backend.handover.presentation.HandoverDtos.LifeStage(
                        pet.getLifeStageId(), stageName, pet.getStageCertainty()), pet.getSex());
    }

    private List<HandoverSnapshot.AlbumFile> album(Pet pet, List<Long> selected) {
        if (selected.isEmpty()) return List.of();
        var recordDates = records.findSelectedAlbumRecords(pet.getUserId(), pet.getId(), selected).stream()
                .collect(Collectors.toMap(CareRecord::getPhotoFileId, CareRecord::getOccurredAt,
                        (first, second) -> first.isAfter(second) ? first : second));
        Map<Long, File> byId = new HashMap<>();
        for (Long id : selected.stream().sorted().toList()) {
            var file = files.findAccessibleForUpdate(id, pet.getUserId(), FileStatus.DELETED)
                    .orElseThrow(() -> new BusinessException(AuthErrorCode.VALIDATION_FAILED));
            boolean recordPhoto = file.getPurpose() == FilePurpose.RECORD_PHOTO && recordDates.containsKey(id);
            boolean albumPhoto = file.getPurpose() == FilePurpose.HANDOVER_PHOTO
                    && pet.getId().equals(file.getAlbumPetId());
            if (!recordPhoto && !albumPhoto) throw new BusinessException(AuthErrorCode.VALIDATION_FAILED);
            byId.put(id, file);
        }
        return selected.stream().map(id -> new HandoverSnapshot.AlbumFile(id,
                recordDates.getOrDefault(id, byId.get(id).getAlbumDate()))).toList();
    }

    private List<HandoverSnapshot.ChecklistItem> checklist(Pet pet) {
        Map<Long, Routine> byId = routines.findAllByPetIdOrderByIdAsc(pet.getId()).stream()
                .collect(Collectors.toMap(Routine::getId, Function.identity()));
        return routineQuery.get(pet.getUserId(), pet.getId()).stream().map(row -> {
            Routine routine = byId.get(row.routineId());
            return new HandoverSnapshot.ChecklistItem(routine.getCareItemId(), row.careItemCode(), routine.getGuidelineVersionId(),
                    row.active(), shareableText(routine.getFoodName()), previewRoutine(row));
        }).toList();
    }

    private PreviewRoutine previewRoutine(PetRoutineResult result) {
        Integer days = result.intervalDays();
        String interval = days == null ? null : days == 1 ? "매일" : days + "일마다";
        return new PreviewRoutine(result.careItemName(), days, interval, null, result.guidelineVersion());
    }

    private String shareableText(String value) {
        return RecordService.containsContact(value) ? null : value;
    }

    private HandoverSnapshot.RecordItem history(CareRecord record, CareItem item) {
        var occurredAt = record.getOccurredAt().atZone(ZONE).toOffsetDateTime();
        return new HandoverSnapshot.RecordItem(record.getCareItemId(), record.getTimePrecision(),
                record.getSkipReasonCode(), shareableText(record.getDetailJson()), shareableText(record.getMemo()),
                record.getGuidelineVersionId(),
                record.getStandardVersionLabel(), new History(occurredAt.toLocalDate(), occurredAt, item.getName(),
                        record.getRecordType(), record.getOutcome(), record.getValueNum(), item.getUnit()));
    }
}
