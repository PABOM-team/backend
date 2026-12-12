package com.pabom.backend.careguideline.application.service;

import com.pabom.backend.careguideline.domain.entity.CareGuidelineVersion;
import com.pabom.backend.careguideline.domain.entity.CareItemDescription;
import com.pabom.backend.careguideline.domain.entity.CareStandard;
import com.pabom.backend.careguideline.domain.error.CareGuidelineQueryErrorCode;
import com.pabom.backend.careguideline.domain.type.GuidelineVersionStatus;
import com.pabom.backend.careguideline.infrastructure.persistence.CareGuidelineVersionJpaRepository;
import com.pabom.backend.careguideline.infrastructure.persistence.CareItemDescriptionJpaRepository;
import com.pabom.backend.careguideline.infrastructure.persistence.CareStandardJpaRepository;
import com.pabom.backend.global.error.BusinessException;
import com.pabom.backend.species.domain.entity.LifeStage;
import com.pabom.backend.species.infrastructure.persistence.LifeStageJpaRepository;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.support.DataAccessUtils;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class ApplicableCareGuidelineService {
    public static final ZoneId SERVICE_ZONE = ZoneId.of("Asia/Seoul");

    private final CareGuidelineVersionJpaRepository versions;
    private final CareStandardJpaRepository standards;
    private final LifeStageJpaRepository lifeStages;
    private final Clock clock;
    private final CareItemDescriptionJpaRepository descriptions;

    public Optional<CareGuidelineVersion> findApplicable() {
        LocalDate today = LocalDate.now(clock.withZone(SERVICE_ZONE));
        List<CareGuidelineVersion> candidates =
                versions.findTop2ByStatusAndEffectiveFromLessThanEqualOrderByEffectiveFromDescIdDesc(
                        GuidelineVersionStatus.PUBLISHED, today);
        if (candidates.isEmpty()) return Optional.empty();
        LocalDate latestDate = candidates.getFirst().getEffectiveFrom();
        if (candidates.size() > 1 && latestDate.equals(candidates.getLast().getEffectiveFrom())) {
            throw new BusinessException(CareGuidelineQueryErrorCode.GUIDELINE_VERSION_CONFLICT);
        }
        return Optional.of(candidates.getFirst());
    }

    public CareGuidelineVersion requireApplicable() {
        return findApplicable().orElseThrow(() ->
                new BusinessException(CareGuidelineQueryErrorCode.APPLICABLE_GUIDELINE_NOT_FOUND));
    }

    public LifeStage requireStage(String code) {
        return lifeStages.findByCode(code).orElseThrow(() ->
                new BusinessException(CareGuidelineQueryErrorCode.CARE_STANDARD_DATA_MISSING));
    }

    public LifeStage guidelineStage(Long actualStageId) {
        LifeStage actual = actualStageId == null ? requireStage("UNKNOWN") : lifeStages.findById(actualStageId)
                .orElseThrow(() -> new BusinessException(CareGuidelineQueryErrorCode.CARE_STANDARD_DATA_MISSING));
        return applyStage(actual, id -> lifeStages.findById(id).orElse(null));
    }

    Map<Long, LifeStage> guidelineStages(Set<Long> actualStageIds) {
        Map<Long, LifeStage> stagesById = lifeStages.findAllById(actualStageIds.stream()
                        .filter(Objects::nonNull).toList()).stream()
                .collect(Collectors.toMap(LifeStage::getId, Function.identity()));
        LifeStage unknown = actualStageIds.contains(null) ? requireStage("UNKNOWN") : null;
        Map<Long, LifeStage> actualById = new HashMap<>(stagesById);
        if (unknown != null) {
            actualById.put(null, unknown);
            stagesById.put(unknown.getId(), unknown);
        }
        Set<Long> fallbackIds = new HashSet<>();
        for (Long id : actualStageIds) {
            LifeStage actual = requireData(actualById.get(id));
            if (!actual.hasOwnGuidelineRules()) {
                Long fallbackId = requireData(actual.getGuidelineFallbackStageId());
                if (!stagesById.containsKey(fallbackId)) fallbackIds.add(fallbackId);
            }
        }
        lifeStages.findAllById(fallbackIds).forEach(stage -> stagesById.put(stage.getId(), stage));
        Map<Long, LifeStage> appliedById = new HashMap<>();
        for (Long id : actualStageIds) {
            LifeStage actual = actualById.get(id);
            appliedById.put(id, applyStage(actual, stagesById::get));
        }
        return appliedById;
    }

    private LifeStage applyStage(LifeStage actual, Function<Long, LifeStage> resolveStage) {
        return actual.hasOwnGuidelineRules() ? actual
                : requireData(resolveStage.apply(requireData(actual.getGuidelineFallbackStageId())));
    }

    private <T> T requireData(T value) {
        if (value == null) throw new BusinessException(CareGuidelineQueryErrorCode.CARE_STANDARD_DATA_MISSING);
        return value;
    }

    List<CareStandard> standards(Long versionId, Long speciesId, Collection<Long> stageIds) {
        return standards.findAllByGuidelineVersionIdAndSpeciesIdAndLifeStageIdIn(versionId, speciesId, stageIds);
    }

    Descriptions descriptions(Collection<Long> versionIds, Long speciesId, Collection<Long> itemIds) {
        if (versionIds.isEmpty() || itemIds.isEmpty()) return new Descriptions(Map.of());
        return new Descriptions(descriptions.findForSpecies(versionIds, speciesId, itemIds).stream()
                .collect(Collectors.groupingBy(row -> new DescriptionKey(
                        row.getGuidelineVersionId(), row.getSpeciesId(), row.getCareItemId()))));
    }

    private record DescriptionKey(Long versionId, Long speciesId, Long itemId) {}

    record Descriptions(Map<DescriptionKey, List<CareItemDescription>> byKey) {
        String get(Long versionId, Long speciesId, Long itemId) {
            CareItemDescription row = DataAccessUtils.singleResult(
                    byKey.get(new DescriptionKey(versionId, speciesId, itemId)));
            if (row == null) {
                row = DataAccessUtils.singleResult(byKey.get(new DescriptionKey(versionId, null, itemId)));
            }
            return row == null ? null : row.getDescriptionText();
        }
    }

    public List<CareStandard> standards(Long versionId, Long speciesId, Long stageId) {
        return standards.findAllByGuidelineVersionIdAndSpeciesIdAndLifeStageId(versionId, speciesId, stageId);
    }
}

