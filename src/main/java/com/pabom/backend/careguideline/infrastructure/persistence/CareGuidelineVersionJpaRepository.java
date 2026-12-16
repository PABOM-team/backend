package com.pabom.backend.careguideline.infrastructure.persistence;

import com.pabom.backend.careguideline.domain.entity.CareGuidelineVersion;
import jakarta.persistence.LockModeType;
import java.util.Optional;
import java.util.List;
import java.time.LocalDate;
import com.pabom.backend.careguideline.domain.type.GuidelineVersionStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface CareGuidelineVersionJpaRepository extends JpaRepository<CareGuidelineVersion, Long> {
    boolean existsByVersionLabel(String versionLabel);
    boolean existsByStatusAndEffectiveFrom(GuidelineVersionStatus status, LocalDate effectiveFrom);
    Optional<CareGuidelineVersion> findByVersionLabel(String versionLabel);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select version from CareGuidelineVersion version where version.versionLabel = :versionLabel")
    Optional<CareGuidelineVersion> findByVersionLabelForUpdate(@Param("versionLabel") String versionLabel);

    Optional<CareGuidelineVersion> findFirstByStatusAndEffectiveFromLessThanEqualOrderByEffectiveFromDescIdDesc(
            GuidelineVersionStatus status, LocalDate effectiveFrom);
    List<CareGuidelineVersion> findTop2ByStatusAndEffectiveFromLessThanEqualOrderByEffectiveFromDescIdDesc(
            GuidelineVersionStatus status, LocalDate effectiveFrom);
}
