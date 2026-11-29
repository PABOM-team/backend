package com.pabom.backend.record.infrastructure.persistence;

import com.pabom.backend.record.domain.entity.Routine;
import java.util.Optional;
import java.util.List;
import java.util.Collection;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import jakarta.persistence.LockModeType;

public interface RoutineJpaRepository extends JpaRepository<Routine, Long> {
    Optional<Routine> findByPetIdAndCareItemIdAndActiveTrue(Long petId, Long careItemId);
    List<Routine> findAllByPetIdOrderByIdAsc(Long petId);
    List<Routine> findAllByPetIdInAndActiveTrue(Collection<Long> petIds);
    boolean existsByPetIdAndCareItemIdIn(Long petId, Collection<Long> careItemIds);
    void deleteAllByPetIdIn(Iterable<Long> petIds);
    void deleteAllByPetId(Long petId);
    @Query("select r.petId from Routine r where r.id = :id")
    Optional<Long> findPetIdById(@Param("id") Long id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from Routine r where r.id=:id")
    Optional<Routine> findByIdForUpdate(@Param("id") Long id);
}
