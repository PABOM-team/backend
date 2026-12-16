package com.pabom.backend.careguideline.infrastructure.persistence;

import com.pabom.backend.careguideline.domain.entity.CareItemCodeMapping;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface CareItemCodeMappingJpaRepository extends JpaRepository<CareItemCodeMapping, Long> {
    List<CareItemCodeMapping> findAllByLegacyCareItemIdInOrGuidelineCareItemIdIn(
            Collection<Long> legacyIds, Collection<Long> guidelineIds);

    Optional<CareItemCodeMapping> findByGuidelineItemCode(String guidelineItemCode);
    Optional<CareItemCodeMapping> findByLegacyCareItemId(Long legacyCareItemId);
    Optional<CareItemCodeMapping> findByGuidelineCareItemId(Long guidelineCareItemId);
}
