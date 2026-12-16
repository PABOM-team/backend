package com.pabom.backend.careguideline.infrastructure.persistence;

import com.pabom.backend.careguideline.domain.entity.CareStandard;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface CareStandardJpaRepository extends JpaRepository<CareStandard, Long> {
    List<CareStandard> findAllByGuidelineVersionId(Long guidelineVersionId);
    List<CareStandard> findAllByGuidelineVersionIdAndSpeciesIdAndLifeStageId(
            Long guidelineVersionId, Long speciesId, Long lifeStageId);
    List<CareStandard> findAllByGuidelineVersionIdAndSpeciesIdAndLifeStageIdIn(
            Long guidelineVersionId, Long speciesId, Collection<Long> stageIds);

    List<CareStandard> findAllByGuidelineVersionIdInAndSpeciesIdAndLifeStageIdAndCareItemIdIn(
            Collection<Long> versionIds, Long speciesId, Long stageId, Collection<Long> itemIds);

    @Query("""
            select s.guidelineVersionId as versionId, s.speciesId as speciesId, s.lifeStageId as stageId,
                   s.careItemId as itemId, s.defaultFoodName as foodName
            from CareStandard s
            where s.guidelineVersionId in :versionIds and s.speciesId in :speciesIds
              and s.lifeStageId in :stageIds and s.careItemId in :itemIds and s.defaultFoodName is not null
            """)
    List<DefaultFood> findDefaultFoods(Collection<Long> versionIds, Collection<Long> speciesIds,
            Collection<Long> stageIds, Collection<Long> itemIds);

    interface DefaultFood {
        Long getVersionId();
        Long getSpeciesId();
        Long getStageId();
        Long getItemId();
        String getFoodName();
    }

    Optional<CareStandard> findByGuidelineVersionIdAndSpeciesIdAndLifeStageIdAndCareItemId(
            Long guidelineVersionId, Long speciesId, Long lifeStageId, Long careItemId);
}
