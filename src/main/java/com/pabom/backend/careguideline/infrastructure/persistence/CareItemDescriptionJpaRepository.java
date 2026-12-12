package com.pabom.backend.careguideline.infrastructure.persistence;

import com.pabom.backend.careguideline.domain.entity.CareItemDescription;
import java.util.Collection;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface CareItemDescriptionJpaRepository extends JpaRepository<CareItemDescription, Long> {
    List<CareItemDescription> findAllByGuidelineVersionId(Long guidelineVersionId);
    @Query("""
            select d from CareItemDescription d
            where d.guidelineVersionId in :versionIds and d.careItemId in :itemIds
              and (d.speciesId = :speciesId or d.speciesId is null)
            """)
    List<CareItemDescription> findForSpecies(Collection<Long> versionIds, Long speciesId,
            Collection<Long> itemIds);
}
