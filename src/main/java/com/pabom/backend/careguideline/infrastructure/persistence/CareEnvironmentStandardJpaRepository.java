package com.pabom.backend.careguideline.infrastructure.persistence;

import com.pabom.backend.careguideline.domain.entity.CareEnvironmentStandard;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface CareEnvironmentStandardJpaRepository extends JpaRepository<CareEnvironmentStandard, Long> {
    boolean existsByGuidelineVersionId(Long guidelineVersionId);

    List<CareEnvironmentStandard> findAllByGuidelineVersionIdAndSpeciesIdOrderByEnvironmentCode(
            Long guidelineVersionId, Long speciesId);
}
