package com.pabom.backend.species.infrastructure.persistence;

import com.pabom.backend.species.domain.entity.LifeStage;
import jakarta.persistence.LockModeType;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

public interface LifeStageJpaRepository extends JpaRepository<LifeStage, Long> {
    Optional<LifeStage> findByCode(String code);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select stage from LifeStage stage where stage.code = 'JUVENILE'")
    Optional<LifeStage> lockJuvenileForGuidelineImport();
}
