package com.pabom.backend.careguideline.application.service;

import com.pabom.backend.careguideline.application.result.PetRoutineResult;
import com.pabom.backend.careguideline.domain.entity.*;
import com.pabom.backend.careguideline.infrastructure.persistence.*;
import com.pabom.backend.global.error.BusinessException;
import com.pabom.backend.pet.domain.entity.Pet;
import com.pabom.backend.pet.domain.error.PetErrorCode;
import com.pabom.backend.pet.domain.repository.PetRepository;
import com.pabom.backend.record.domain.entity.CareItem;
import com.pabom.backend.record.domain.entity.Routine;
import com.pabom.backend.record.domain.type.CycleSource;
import com.pabom.backend.record.infrastructure.persistence.CareItemJpaRepository;
import com.pabom.backend.record.infrastructure.persistence.CareRecordJpaRepository;
import com.pabom.backend.record.infrastructure.persistence.CareRecordJpaRepository.LatestRoutineOccurrence;
import com.pabom.backend.record.infrastructure.persistence.RoutineJpaRepository;
import com.pabom.backend.species.domain.entity.LifeStage;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class PetRoutineQueryService {
    private final PetRepository pets;
    private final RoutineJpaRepository routines;
    private final CareItemJpaRepository careItems;
    private final CareItemCodeMappingJpaRepository mappings;
    private final CareGuidelineVersionJpaRepository versions;
    private final CareStandardJpaRepository standards;
    private final ApplicableCareGuidelineService applicableGuidelines;
    private final CareRecordJpaRepository records;
    private final RoutineDueDateCalculator dueDates;
    private final Clock clock;

    public List<PetRoutineResult> get(Long userId, Long petId) {
        Pet pet = pets.findByIdAndUserId(petId, userId)
                .orElseThrow(() -> new BusinessException(PetErrorCode.PET_NOT_FOUND));
        List<Routine> all = routines.findAllByPetIdOrderByIdAsc(petId);
        ItemMappings itemMappings = itemMappings(all);
        Map<Long, Routine> deduplicated = itemMappings.deduplicate(all);
        Set<Long> itemIds = deduplicated.keySet();
        Map<Long, CareItem> itemById = careItems.findAllById(itemIds).stream()
                .collect(Collectors.toMap(CareItem::getId, Function.identity()));

        Optional<CareGuidelineVersion> current = applicableGuidelines.findApplicable();
        Long currentId = current.map(CareGuidelineVersion::getId).orElse(null);
        LifeStage stage = applicableGuidelines.guidelineStage(pet.getLifeStageId());
        Set<Long> versionIds = deduplicated.values().stream().map(routine -> versionId(routine, currentId))
                .filter(Objects::nonNull).collect(Collectors.toSet());
        Set<Long> otherVersionIds = new HashSet<>(versionIds);
        otherVersionIds.remove(currentId);
        Map<Long, CareGuidelineVersion> versionById = versions.findAllById(otherVersionIds).stream()
                .collect(Collectors.toMap(CareGuidelineVersion::getId, Function.identity()));
        current.ifPresent(version -> versionById.put(version.getId(), version));
        Map<StandardKey, CareStandard> standardByKey = versionIds.isEmpty() ? Map.of()
                : standards.findAllByGuidelineVersionIdInAndSpeciesIdAndLifeStageIdAndCareItemIdIn(
                        versionIds, pet.getSpeciesId(), stage.getId(), itemIds).stream()
                        .collect(Collectors.toMap(standard -> new StandardKey(standard.getGuidelineVersionId(),
                                standard.getSpeciesId(), standard.getLifeStageId(), standard.getCareItemId()),
                                Function.identity()));
        var descriptions = applicableGuidelines.descriptions(versionIds, pet.getSpeciesId(), itemIds);
        List<Long> activeRoutineIds = deduplicated.values().stream()
                .filter(routine -> routine.isActive() && routine.getIntervalDays() != null)
                .map(Routine::getId).toList();
        Map<Long, Instant> latestOccurredAt = activeRoutineIds.isEmpty() ? Map.of()
                : records.findLatestRoutineOccurrences(userId, activeRoutineIds).stream()
                        .collect(Collectors.toMap(LatestRoutineOccurrence::getRoutineId,
                                LatestRoutineOccurrence::getOccurredAt));
        var today = dueDates.toServiceDate(clock.instant());

        return deduplicated.entrySet().stream().map(entry -> {
            Routine routine = entry.getValue();
            Long canonicalItemId = entry.getKey();
            CareItem item = itemById.get(canonicalItemId);
            Long versionId = versionId(routine, currentId);
            CareStandard standard = versionId == null ? null
                    : standardByKey.get(new StandardKey(versionId, pet.getSpeciesId(), stage.getId(), canonicalItemId));
            String description = versionId == null ? null
                    : descriptions.get(versionId, pet.getSpeciesId(), canonicalItemId);
            Integer interval = routine.getIntervalDays();
            boolean custom = routine.getCycleSource() == CycleSource.USER_CUSTOM;
            Boolean outOfRange = custom || standard == null || interval == null ? null
                    : interval < standard.getMinDays() || interval > standard.getMaxDays();
            String code = itemMappings.code(routine, item);
            String name = item == null ? null : item.getName();
            CareGuidelineVersion version = versionId == null ? null : versionById.get(versionId);
            Instant effectiveDueAt = dueDates.effectiveDueAt(routine, latestOccurredAt.get(routine.getId()), today);
            return new PetRoutineResult(routine.getId(), petId, code, name, routine.isActive(), interval,
                    routine.getCycleSource() == null ? CycleSource.USER_CUSTOM : routine.getCycleSource(),
                    custom || standard == null ? null : standard.getDefaultCycleDays(),
                    custom || standard == null ? null : standard.getMinDays(),
                    custom || standard == null ? null : standard.getMaxDays(), outOfRange,
                    effectiveDueAt == null ? null : OffsetDateTime.ofInstant(
                            effectiveDueAt, RoutineDueDateCalculator.SERVICE_ZONE),
                    routine.getStartDate(),
                    version == null ? null : version.getVersionLabel(),
                    standard == null ? item == null ? null : item.getGuidelineRecordType() : standard.getRecordType(),
                    routine.getFoodName() != null ? routine.getFoodName()
                            : standard == null ? null : standard.getDefaultFoodName(),
                    description);
        }).toList();
    }

    Map<Long, String> defaultFoodNames(List<Pet> ownedPets, List<Routine> all, ItemMappings itemMappings) {
        Long currentId = applicableGuidelines.findApplicable().map(CareGuidelineVersion::getId).orElse(null);
        Map<Long, LifeStage> stages = applicableGuidelines.guidelineStages(ownedPets.stream()
                .map(Pet::getLifeStageId).collect(Collectors.toSet()));
        Map<Long, List<Routine>> byPet = all.stream().collect(Collectors.groupingBy(Routine::getPetId));
        Map<Long, StandardKey> keysByRoutineId = new HashMap<>();
        for (Pet pet : ownedPets) {
            for (var entry : itemMappings.deduplicate(byPet.getOrDefault(pet.getId(), List.of())).entrySet()) {
                Routine routine = entry.getValue();
                Long versionId = versionId(routine, currentId);
                if (routine.isActive() && routine.getIntervalDays() != null
                        && routine.getFoodName() == null && versionId != null) {
                    keysByRoutineId.put(routine.getId(), new StandardKey(versionId, pet.getSpeciesId(),
                            stages.get(pet.getLifeStageId()).getId(), entry.getKey()));
                }
            }
        }
        if (keysByRoutineId.isEmpty()) return Map.of();

        Collection<StandardKey> keys = keysByRoutineId.values();
        Map<StandardKey, String> foodByKey = standards.findDefaultFoods(
                        keys.stream().map(StandardKey::versionId).collect(Collectors.toSet()),
                        keys.stream().map(StandardKey::speciesId).collect(Collectors.toSet()),
                        keys.stream().map(StandardKey::stageId).collect(Collectors.toSet()),
                        keys.stream().map(StandardKey::itemId).collect(Collectors.toSet())).stream()
                .filter(food -> !food.getFoodName().isBlank())
                .collect(Collectors.toMap(food -> new StandardKey(food.getVersionId(), food.getSpeciesId(),
                        food.getStageId(), food.getItemId()), CareStandardJpaRepository.DefaultFood::getFoodName));
        Map<Long, String> result = new HashMap<>();
        keysByRoutineId.forEach((id, key) -> {
            String food = foodByKey.get(key);
            if (food != null) result.put(id, food);
        });
        return result;
    }

    private Long versionId(Routine routine, Long currentId) {
        return routine.getGuidelineVersionId() != null ? routine.getGuidelineVersionId() : currentId;
    }

    ItemMappings itemMappings(List<Routine> all) {
        Set<Long> ids = all.stream().map(Routine::getCareItemId).collect(Collectors.toSet());
        List<CareItemCodeMapping> rows = ids.isEmpty() ? List.of()
                : mappings.findAllByLegacyCareItemIdInOrGuidelineCareItemIdIn(ids, ids);
        return new ItemMappings(
                rows.stream().collect(Collectors.toMap(CareItemCodeMapping::getLegacyCareItemId, Function.identity())),
                rows.stream().map(CareItemCodeMapping::getGuidelineCareItemId)
                        .filter(Objects::nonNull).collect(Collectors.toSet()));
    }

    record ItemMappings(Map<Long, CareItemCodeMapping> byLegacy, Set<Long> guidelineIds) {
        Long canonicalItemId(Routine routine) {
            CareItemCodeMapping mapping = byLegacy.get(routine.getCareItemId());
            return mapping != null && mapping.getGuidelineCareItemId() != null
                    ? mapping.getGuidelineCareItemId() : routine.getCareItemId();
        }

        String code(Routine routine, CareItem item) {
            CareItemCodeMapping mapping = byLegacy.get(routine.getCareItemId());
            return mapping == null ? (item == null ? null : item.getCode()) : mapping.getGuidelineItemCode();
        }

        Map<Long, Routine> deduplicate(List<Routine> all) {
            Map<Long, Routine> byItem = new LinkedHashMap<>();
            for (Routine routine : all) {
                Long itemId = canonicalItemId(routine);
                if (!byItem.containsKey(itemId) || guidelineIds.contains(routine.getCareItemId())) {
                    byItem.put(itemId, routine);
                }
            }
            return byItem;
        }
    }

    private record StandardKey(Long versionId, Long speciesId, Long stageId, Long itemId) {}
}
